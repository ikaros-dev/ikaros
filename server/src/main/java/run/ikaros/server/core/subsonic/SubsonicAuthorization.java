package run.ikaros.server.core.subsonic;

import java.util.List;
import java.util.Set;
import org.springframework.http.HttpMethod;
import run.ikaros.api.constant.SecurityConst.Authorization.Target;
import run.ikaros.server.security.authorization.AuthorityMatcher;

/**
 * Subsonic 接口授权规则.
 * Subsonic 协议使用独立的 u/p 认证参数，认证成功只代表身份合法，仍需按方法校验调用者权限；
 * 这里复用核心 API 的权限目标与匹配语义，默认拒绝未列出的方法.
 */
public final class SubsonicAuthorization {

    /**
     * 已认证但无权限时返回的 Subsonic 错误码.
     */
    public static final int NOT_AUTHORIZED_CODE = 50;

    /**
     * 读取音乐目录（专辑、歌曲、艺术家、封面）所需的权限目标，
     * 与核心 API 查询同源数据所需的权限目标一致.
     */
    private static final List<String> CATALOG_READ_TARGETS = List.of(
        Target.API_CORE_MUSIC, Target.API_CORE_SUBJECT, Target.API_CORE_SUBJECTS);

    /**
     * 读取歌曲资源（音频流、播放记录）所需的权限目标.
     */
    private static final List<String> SONG_RESOURCE_TARGETS = List.of(
        Target.API_CORE_MUSIC, Target.API_CORE_SUBJECT, Target.API_CORE_SUBJECTS,
        Target.API_CORE_EPISODE, Target.API_CORE_EPISODES);

    /**
     * 管理歌单所需的专属权限目标.
     */
    private static final List<String> PLAYLIST_TARGETS = List.of(Target.API_CORE_PLAYLIST);

    private SubsonicAuthorization() {
    }

    /**
     * 判断已认证的 Subsonic 请求上下文是否有权调用指定方法.
     *
     * @param context 已通过认证的请求上下文，包含用户持有的权限集合
     * @param method  Subsonic 方法名，如 getArtists、createPlaylist
     * @return true 表示允许调用
     */
    public static boolean isAllowed(SubsonicContext context, String method) {
        if (context == null || !context.isAuthenticated() || method == null) {
            return false;
        }
        if ("ping".equals(method)) {
            return true;
        }
        Set<String> authorities = context.getAuthorities();
        boolean master = AuthorityMatcher.isMaster(authorities);
        return switch (method) {
            case "getArtists", "getArtist", "getAlbum", "getSong", "getAlbumList2",
                 "search2", "getCoverArt" ->
                master || allows(authorities, CATALOG_READ_TARGETS, HttpMethod.GET);
            case "stream", "scrobble" ->
                master || allows(authorities, SONG_RESOURCE_TARGETS, HttpMethod.GET);
            case "getPlaylists", "getPlaylist" ->
                master || allows(authorities, PLAYLIST_TARGETS, HttpMethod.GET);
            case "createPlaylist" ->
                master || allows(authorities, PLAYLIST_TARGETS, HttpMethod.POST);
            case "deletePlaylist" ->
                master || allows(authorities, PLAYLIST_TARGETS, HttpMethod.DELETE);
            default -> false;
        };
    }

    private static boolean allows(Set<String> authorities, List<String> targets,
                                  HttpMethod method) {
        return targets.stream()
            .anyMatch(target -> AuthorityMatcher.anyTargetMatches(authorities, target, method));
    }
}
