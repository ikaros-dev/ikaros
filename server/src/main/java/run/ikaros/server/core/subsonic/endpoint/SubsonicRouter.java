package run.ikaros.server.core.subsonic.endpoint;

import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.HandlerFunction;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import run.ikaros.api.core.subsonic.SubsonicResponse;
import run.ikaros.api.core.subsonic.SubsonicResponse.SubsonicResponseBody;
import run.ikaros.server.core.subsonic.SubsonicAuthenticationException;
import run.ikaros.server.core.subsonic.SubsonicAuthorization;
import run.ikaros.server.core.subsonic.SubsonicContext;
import run.ikaros.server.core.subsonic.service.SubsonicService;

/**
 * Subsonic API 路由.
 * 实现 Subsonic REST API 协议的核心端点.
 *
 * @author Nekoli
 */
@Slf4j
@Component
public class SubsonicRouter implements RouterFunction<ServerResponse> {

    /**
     * Subsonic 通用错误码.
     */
    private static final int ERROR_CODE_GENERIC = 70;
    /**
     * 内部错误时对外返回的固定提示，避免在响应中泄露异常细节.
     */
    private static final String INTERNAL_ERROR_MESSAGE = "服务器内部错误";
    /**
     * 已认证但无权限时对外返回的固定提示.
     */
    private static final String NOT_AUTHORIZED_MESSAGE = "无权限执行该操作";

    private final SubsonicService subsonicService;

    public SubsonicRouter(SubsonicService subsonicService) {
        this.subsonicService = subsonicService;
    }

    @Override
    public Mono<HandlerFunction<ServerResponse>> route(ServerRequest request) {
        String path = request.path();
        if (!path.startsWith("/rest/")) {
            return Mono.empty();
        }
        return Mono.just(handler(request));
    }

    private HandlerFunction<ServerResponse> handler(ServerRequest request) {
        return req -> handleRequest(request);
    }

    @Override
    public void accept(RouterFunctions.Visitor visitor) {
        visitor.unknown(this);
    }

    private Mono<ServerResponse> handleRequest(ServerRequest request) {
        String path = request.path();
        String method = extractMethod(path);

        // 提取认证参数
        String u = request.queryParam("u").orElse("");
        String p = request.queryParam("p").orElse("");
        String t = request.queryParam("t").orElse("");
        String s = request.queryParam("s").orElse("");
        String f = request.queryParam("f").orElse("json");

        // 所有 /rest/** 方法（含 ping、stream、歌单写操作）必须先完成认证，不存在匿名放行分支
        return subsonicService.authenticate(u, p, t, s, isSecureTransport(request))
            .flatMap(ctx -> processRequest(ctx, method, request))
            .onErrorResume(e -> {
                if (e instanceof SubsonicAuthenticationException authException) {
                    log.warn("Subsonic 认证失败: path={}", path);
                    return formatResponse(errorBody(authException.getCode(),
                        SubsonicAuthenticationException.WRONG_CREDENTIALS_MESSAGE), f);
                }
                log.error("Subsonic API 处理失败: path={}", path, e);
                return formatResponse(errorBody(ERROR_CODE_GENERIC, INTERNAL_ERROR_MESSAGE), f);
            });
    }

    private Mono<ServerResponse> processRequest(SubsonicContext ctx,
                                                  String method,
                                                  ServerRequest request) {
        // 认证只确认调用者身份，仍需按方法校验其是否拥有对应资源的权限
        if (!SubsonicAuthorization.isAllowed(ctx, method)) {
            log.warn("Subsonic 授权失败: user={}, method={}",
                ctx == null ? null : ctx.getUsername(), method);
            return formatResponse(errorBody(SubsonicAuthorization.NOT_AUTHORIZED_CODE,
                NOT_AUTHORIZED_MESSAGE), "json");
        }
        // stream 和 getCoverArt 返回二进制流，单独处理
        if ("stream".equals(method)) {
            String id = request.queryParam("id").orElse("");
            return handleStream(id);
        }
        if ("getCoverArt".equals(method)) {
            String id = request.queryParam("id").orElse("");
            int size = Integer.parseInt(request.queryParam("size").orElse("0"));
            return handleCoverArt(id, size);
        }

        // 其余方法返回 JSON
        Mono<SubsonicResponseBody> bodyMono = switch (method) {
            case "ping" -> subsonicService.ping();
            case "getArtists" -> subsonicService.getArtists();
            case "getArtist" -> {
                String id = request.queryParam("id").orElse("");
                yield subsonicService.getArtist(id);
            }
            case "getAlbum" -> {
                String id = request.queryParam("id").orElse("");
                yield subsonicService.getAlbum(id);
            }
            case "getSong" -> {
                String id = request.queryParam("id").orElse("");
                yield subsonicService.getSong(id);
            }
            case "getAlbumList2" -> {
                String type = request.queryParam("type").orElse("random");
                int size = Integer.parseInt(request.queryParam("size").orElse("10"));
                int offset = Integer.parseInt(request.queryParam("offset").orElse("0"));
                yield subsonicService.getAlbumList2(type, size, offset);
            }
            case "search2" -> {
                String query = request.queryParam("query").orElse("");
                int artistCount = Integer.parseInt(
                    request.queryParam("artistCount").orElse("20"));
                int albumCount = Integer.parseInt(
                    request.queryParam("albumCount").orElse("20"));
                int songCount = Integer.parseInt(
                    request.queryParam("songCount").orElse("20"));
                yield subsonicService.search2(query, artistCount, albumCount, songCount);
            }
            case "getPlaylists" -> subsonicService.getPlaylists(ctx);
            case "getPlaylist" -> {
                String id = request.queryParam("id").orElse("");
                yield subsonicService.getPlaylist(ctx, id);
            }
            case "createPlaylist" -> {
                String id = request.queryParam("playlistId").orElse("");
                String name = request.queryParam("name").orElse("");
                List<String> songIds =
                    request.queryParams().getOrDefault("songId", List.of());
                yield subsonicService.createPlaylist(ctx, id, name, songIds);
            }
            case "deletePlaylist" -> {
                String id = request.queryParam("id").orElse("");
                yield subsonicService.deletePlaylist(ctx, id);
            }
            case "scrobble" -> {
                String id = request.queryParam("id").orElse("");
                long time = Long.parseLong(request.queryParam("time").orElse("0"));
                boolean submission = Boolean.parseBoolean(
                    request.queryParam("submission").orElse("true"));
                yield subsonicService.scrobble(id, time, submission);
            }
            default -> Mono.just(
                errorBody(ERROR_CODE_GENERIC, "未知方法: " + method)
            );
        };
        return bodyMono.flatMap(body -> formatResponse(body, "json"));
    }

    private Mono<ServerResponse> handleStream(String id) {
        return subsonicService.stream(id)
            .flatMap(resource -> ServerResponse.ok()
                .contentType(MediaType.parseMediaType("audio/mpeg"))
                .bodyValue(resource))
            .onErrorResume(e -> {
                log.error("Subsonic 音频流获取失败: id={}", id, e);
                return formatResponse(errorBody(ERROR_CODE_GENERIC, "音频流不可用"), "json");
            });
    }

    private Mono<ServerResponse> handleCoverArt(String id, int size) {
        return subsonicService.getCoverArt(id, size)
            .flatMap(resource -> ServerResponse.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .bodyValue(resource))
            .onErrorResume(e -> {
                log.error("Subsonic 封面获取失败: id={}", id, e);
                return formatResponse(errorBody(ERROR_CODE_GENERIC, "封面不可用"), "json");
            });
    }

    private Mono<ServerResponse> formatResponse(SubsonicResponseBody body, String format) {
        SubsonicResponse response = SubsonicResponse.builder().body(body).build();
        String json = run.ikaros.server.infra.utils.JsonUtils.obj2Json(response);
        if (json == null) {
            json = "{\"subsonic-response\":{\"status\":\"failed\","
                + "\"version\":\"1.16.0\",\"type\":\"ikaros\","
                + "\"serverVersion\":\"1.2.1\"}}";
        }
        return ServerResponse.ok()
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(json);
    }

    /**
     * 构造 Subsonic 失败响应体，只使用固定的对外提示，不携带内部异常信息.
     *
     * @param code    错误码
     * @param message 对外提示
     * @return Subsonic 响应体
     */
    private SubsonicResponseBody errorBody(int code, String message) {
        return SubsonicResponseBody.builder()
            .status("failed")
            .version("1.16.0")
            .type("ikaros")
            .serverVersion("1.2.1")
            .error(SubsonicResponse.Error.builder()
                .code(code).message(message).build())
            .build();
    }

    /**
     * 判断当前请求是否通过安全传输访问.
     * 优先使用连接自身的 TLS 信息，其次使用请求 scheme，最后兼容反向代理的 X-Forwarded-Proto 头.
     *
     * @param request Subsonic 请求
     * @return 是否为安全传输
     */
    private boolean isSecureTransport(ServerRequest request) {
        if (request.exchange().getRequest().getSslInfo() != null) {
            return true;
        }
        String scheme = request.exchange().getRequest().getURI().getScheme();
        if ("https".equalsIgnoreCase(scheme)) {
            return true;
        }
        String forwardedProto = request.headers().firstHeader("X-Forwarded-Proto");
        return forwardedProto != null && "https".equalsIgnoreCase(forwardedProto.trim());
    }

    private String extractMethod(String path) {
        // /rest/ping.view → ping
        // /rest/getArtists → getArtists
        String name = path.substring("/rest/".length());
        if (name.endsWith(".view")) {
            name = name.substring(0, name.length() - ".view".length());
        }
        return name;
    }
}
