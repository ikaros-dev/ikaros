package run.ikaros.server.core.subsonic.service;

import reactor.core.publisher.Mono;
import run.ikaros.api.core.subsonic.SubsonicResponse.SubsonicResponseBody;
import run.ikaros.server.core.subsonic.SubsonicAuthenticationException;
import run.ikaros.server.core.subsonic.SubsonicContext;

/**
 * Subsonic API 服务接口.
 * 实现 Subsonic 协议的核心方法，提供音乐流媒体浏览、播放、搜索和歌单管理功能.
 *
 * @author Nekoli
 */
public interface SubsonicService {

    /**
     * 认证 Subsonic 客户端请求的凭据.
     * 仅支持 Subsonic 协议中基于明文密码（或 enc: 十六进制编码密码）的认证方式，
     * 且密码必须通过安全传输发送；token/salt 方式因存量密码为 bcrypt 无法验证，一律拒绝.
     *
     * @param username        请求参数 u，用户名
     * @param password        请求参数 p，明文密码或 enc: 前缀的十六进制密码
     * @param token           请求参数 t，令牌认证令牌，当前不支持
     * @param salt            请求参数 s，令牌认证盐值，当前不支持
     * @param secureTransport 当前请求是否通过安全传输（HTTPS）访问
     * @return 认证成功后的请求上下文，包含用户 ID 与用户名
     * @throws SubsonicAuthenticationException 认证失败时以错误信号返回，错误码固定为 40
     */
    Mono<SubsonicContext> authenticate(String username, String password,
                                       String token, String salt,
                                       boolean secureTransport);

    /**
     * ping — 检查服务状态.
     */
    Mono<SubsonicResponseBody> ping();

    /**
     * getArtists — 获取所有艺术家列表.
     */
    Mono<SubsonicResponseBody> getArtists();

    /**
     * getArtist — 获取艺术家详情（含专辑）.
     */
    Mono<SubsonicResponseBody> getArtist(String artistId);

    /**
     * getAlbum — 获取专辑详情（含歌曲）.
     */
    Mono<SubsonicResponseBody> getAlbum(String albumId);

    /**
     * getSong — 获取歌曲详情.
     */
    Mono<SubsonicResponseBody> getSong(String songId);

    /**
     * getAlbumList2 — 获取专辑列表（按类型）.
     */
    Mono<SubsonicResponseBody> getAlbumList2(String type, int size, int offset);

    /**
     * search2 — 搜索.
     */
    Mono<SubsonicResponseBody> search2(String query, int artistCount,
                                       int albumCount, int songCount);

    /**
     * stream — 获取音频流.
     */
    Mono<org.springframework.core.io.Resource> stream(String songId);

    /**
     * getCoverArt — 获取封面图.
     */
    Mono<org.springframework.core.io.Resource> getCoverArt(String albumId, int size);

    /**
     * getPlaylists — 获取歌单列表.
     *
     * @param ctx 已认证的 Subsonic 请求上下文
     * @return 当前用户可见的歌单列表
     */
    Mono<SubsonicResponseBody> getPlaylists(SubsonicContext ctx);

    /**
     * getPlaylist — 获取歌单详情（含歌曲）.
     *
     * @param ctx        已认证的 Subsonic 请求上下文
     * @param playlistId 歌单 ID
     * @return 歌单详情
     */
    Mono<SubsonicResponseBody> getPlaylist(SubsonicContext ctx, String playlistId);

    /**
     * createPlaylist — 创建或更新歌单.
     *
     * @param ctx        已认证的 Subsonic 请求上下文
     * @param playlistId 歌单 ID，为空时表示新建
     * @param name       歌单名称
     * @param songIds    歌曲 ID 列表
     * @return 操作结果
     */
    Mono<SubsonicResponseBody> createPlaylist(SubsonicContext ctx, String playlistId, String name,
                                               java.util.List<String> songIds);

    /**
     * deletePlaylist — 删除歌单.
     *
     * @param ctx        已认证的 Subsonic 请求上下文
     * @param playlistId 歌单 ID
     * @return 操作结果
     */
    Mono<SubsonicResponseBody> deletePlaylist(SubsonicContext ctx, String playlistId);

    /**
     * scrobble — 记录播放.
     */
    Mono<SubsonicResponseBody> scrobble(String songId, long time, boolean submission);
}
