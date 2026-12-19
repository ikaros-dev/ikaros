package run.ikaros.server.core.subsonic;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.constant.SecurityConst.Authorization.Target;
import run.ikaros.api.store.enums.AuthorityType;

/**
 * SubsonicAuthorization 单元测试.
 * 验证认证成功后的权限校验按方法精确生效：无角色用户被拒绝，持有对应核心 API 权限或 MASTER 的用户被放行.
 */
class SubsonicAuthorizationTest {

    private static final String DIVIDE = SecurityConst.AUTHORITY_DIVIDE;

    private static final List<String> ALL_METHODS = List.of(
        "ping", "getArtists", "getArtist", "getAlbum", "getSong", "getAlbumList2",
        "search2", "stream", "getCoverArt", "getPlaylists", "getPlaylist",
        "createPlaylist", "deletePlaylist", "scrobble");

    private static final List<String> CATALOG_READ_METHODS = List.of(
        "getArtists", "getArtist", "getAlbum", "getSong", "getAlbumList2",
        "search2", "getCoverArt");

    private SubsonicContext context(String... authorities) {
        return SubsonicContext.builder()
            .userId(UUID.randomUUID())
            .username("user")
            .authenticated(true)
            .authorities(new HashSet<>(Arrays.asList(authorities)))
            .build();
    }

    private String apiAuthority(String target, String method) {
        return AuthorityType.API.name() + DIVIDE + target + DIVIDE + method;
    }

    private String masterAuthority() {
        return AuthorityType.ALL.name() + DIVIDE + Target.ALL + DIVIDE
            + SecurityConst.Authorization.Authority.ALL;
    }

    @Test
    void deny_unauthenticatedContext() {
        SubsonicContext anonymous = SubsonicContext.builder().username("user").build();
        assertThat(SubsonicAuthorization.isAllowed(anonymous, "ping")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(anonymous, "getArtists")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(null, "ping")).isFalse();
    }

    @Test
    void allow_ping_forAuthenticatedUserWithoutAuthority() {
        assertThat(SubsonicAuthorization.isAllowed(context(), "ping")).isTrue();
    }

    @Test
    void deny_noRoleUser_forEveryBusinessMethod() {
        SubsonicContext noRole = context();
        for (String method : ALL_METHODS) {
            if ("ping".equals(method)) {
                continue;
            }
            assertThat(SubsonicAuthorization.isAllowed(noRole, method))
                .as("method=%s", method).isFalse();
        }
    }

    @Test
    void deny_noRoleUserForCatalogReadsAndPlaylistWrites() {
        SubsonicContext noRole = context();
        assertThat(SubsonicAuthorization.isAllowed(noRole, "getArtists")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(noRole, "getPlaylists")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(noRole, "createPlaylist")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(noRole, "deletePlaylist")).isFalse();
    }

    @Test
    void allow_master_forEveryMethod() {
        SubsonicContext master = context(masterAuthority());
        for (String method : ALL_METHODS) {
            assertThat(SubsonicAuthorization.isAllowed(master, method))
                .as("method=%s", method).isTrue();
        }
    }

    @Test
    void allow_subjectRead_forCatalogReadMethods() {
        SubsonicContext reader = context(apiAuthority(Target.API_CORE_SUBJECT, "HTTP_GET"));
        for (String method : CATALOG_READ_METHODS) {
            assertThat(SubsonicAuthorization.isAllowed(reader, method))
                .as("method=%s", method).isTrue();
        }
        assertThat(SubsonicAuthorization.isAllowed(reader, "getPlaylists")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(reader, "createPlaylist")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(reader, "deletePlaylist")).isFalse();
    }

    @Test
    void allow_pluralSubjectsOrMusicTarget_forCatalogReads() {
        for (String target : List.of(Target.API_CORE_SUBJECTS, Target.API_CORE_MUSIC)) {
            SubsonicContext reader = context(apiAuthority(target, "HTTP_GET"));
            assertThat(SubsonicAuthorization.isAllowed(reader, "getArtists")).isTrue();
            assertThat(SubsonicAuthorization.isAllowed(reader, "getCoverArt")).isTrue();
        }
    }

    @Test
    void allow_episodeRead_forStreamAndScrobbleOnly() {
        SubsonicContext episodeReader = context(apiAuthority(Target.API_CORE_EPISODE, "HTTP_GET"));
        assertThat(SubsonicAuthorization.isAllowed(episodeReader, "stream")).isTrue();
        assertThat(SubsonicAuthorization.isAllowed(episodeReader, "scrobble")).isTrue();
        assertThat(SubsonicAuthorization.isAllowed(episodeReader, "getArtists")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(episodeReader, "getCoverArt")).isFalse();
    }

    @Test
    void allow_playlistGet_forPlaylistReadMethodsOnly() {
        SubsonicContext playlistReader = context(
            apiAuthority(Target.API_CORE_PLAYLIST, "HTTP_GET"));
        assertThat(SubsonicAuthorization.isAllowed(playlistReader, "getPlaylists")).isTrue();
        assertThat(SubsonicAuthorization.isAllowed(playlistReader, "getPlaylist")).isTrue();
        assertThat(SubsonicAuthorization.isAllowed(playlistReader, "createPlaylist")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(playlistReader, "deletePlaylist")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(playlistReader, "getArtists")).isFalse();
    }

    @Test
    void allow_playlistPost_forCreateOnly() {
        SubsonicContext playlistWriter = context(
            apiAuthority(Target.API_CORE_PLAYLIST, "HTTP_POST"));
        assertThat(SubsonicAuthorization.isAllowed(playlistWriter, "createPlaylist")).isTrue();
        assertThat(SubsonicAuthorization.isAllowed(playlistWriter, "getPlaylists")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(playlistWriter, "deletePlaylist")).isFalse();
    }

    @Test
    void allow_playlistDelete_forDeleteOnly() {
        SubsonicContext playlistDeleter = context(
            apiAuthority(Target.API_CORE_PLAYLIST, "HTTP_DELETE"));
        assertThat(SubsonicAuthorization.isAllowed(playlistDeleter, "deletePlaylist")).isTrue();
        assertThat(SubsonicAuthorization.isAllowed(playlistDeleter, "createPlaylist")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(playlistDeleter, "getPlaylists")).isFalse();
    }

    @Test
    void deny_similarPrefixAuthority_doesNotGrantPlaylistPermission() {
        SubsonicContext similarTarget = context(
            apiAuthority("/api/v1/playlists/**", "HTTP_GET"));
        assertThat(SubsonicAuthorization.isAllowed(similarTarget, "getPlaylists")).isFalse();
    }

    @Test
    void deny_unknownMethod_byDefault() {
        SubsonicContext master = context(masterAuthority());
        assertThat(SubsonicAuthorization.isAllowed(master, "unknownMethod")).isFalse();
        assertThat(SubsonicAuthorization.isAllowed(master, null)).isFalse();
    }

    @Test
    void allow_allTypeHttpGet_forCatalogReadsButNotPlaylistWrite() {
        String allHttpGet = AuthorityType.ALL.name() + DIVIDE + Target.ALL + DIVIDE
            + SecurityConst.Authorization.Authority.HTTP_GET;
        SubsonicContext limited = context(allHttpGet);
        assertThat(SubsonicAuthorization.isAllowed(limited, "getArtists")).isTrue();
        assertThat(SubsonicAuthorization.isAllowed(limited, "getPlaylists")).isTrue();
        assertThat(SubsonicAuthorization.isAllowed(limited, "createPlaylist")).isFalse();
    }
}

