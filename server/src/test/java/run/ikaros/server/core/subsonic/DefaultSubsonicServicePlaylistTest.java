package run.ikaros.server.core.subsonic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.constant.SecurityConst.Authorization.Target;
import run.ikaros.api.core.subsonic.SubsonicResponse.SubsonicResponseBody;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.api.store.enums.AuthorityType;
import run.ikaros.server.core.attachment.service.AttachmentService;
import run.ikaros.server.core.episode.EpisodeService;
import run.ikaros.server.core.music.service.MusicService;
import run.ikaros.server.core.subject.service.SubjectService;
import run.ikaros.server.core.subsonic.service.impl.DefaultSubsonicService;
import run.ikaros.server.store.entity.EpisodeListEntity;
import run.ikaros.server.store.entity.UserEntity;
import run.ikaros.server.store.repository.EpisodeListEpisodeRepository;
import run.ikaros.server.store.repository.EpisodeListRepository;
import run.ikaros.server.store.repository.SubjectRepository;
import run.ikaros.server.store.repository.UserRepository;

/**
 * DefaultSubsonicService 歌单归属与歌单权限单元测试.
 * 验证非创建者无法读取、修改、删除他人歌单，新建歌单会记录创建者，MASTER 可管理全部歌单.
 */
@ExtendWith(MockitoExtension.class)
class DefaultSubsonicServicePlaylistTest {

    private static final UUID USER_ID = UuidV7Utils.generateUuid();
    private static final UUID OTHER_ID = UuidV7Utils.generateUuid();
    private static final String USERNAME = "viewer";

    @Mock
    private MusicService musicService;
    @Mock
    private SubjectService subjectService;
    @Mock
    private SubjectRepository subjectRepository;
    @Mock
    private EpisodeService episodeService;
    @Mock
    private AttachmentService attachmentService;
    @Mock
    private EpisodeListRepository episodeListRepository;
    @Mock
    private EpisodeListEpisodeRepository episodeListEpisodeRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private ReactiveUserDetailsService userDetailsService;

    private DefaultSubsonicService subsonicService;

    @BeforeEach
    void setUp() {
        subsonicService = new DefaultSubsonicService(musicService, subjectService,
            subjectRepository, episodeService, attachmentService, episodeListRepository,
            episodeListEpisodeRepository, userRepository, passwordEncoder, userDetailsService);
    }

    private SubsonicContext context(UUID userId, String username, String... authorities) {
        return SubsonicContext.builder()
            .userId(userId)
            .username(username)
            .authenticated(true)
            .authorities(new HashSet<>(Arrays.asList(authorities)))
            .build();
    }

    private String apiAuthority(String target, String method) {
        return AuthorityType.API.name() + SecurityConst.AUTHORITY_DIVIDE + target
            + SecurityConst.AUTHORITY_DIVIDE + method;
    }

    private String playlistGetAuthority() {
        return apiAuthority(Target.API_CORE_PLAYLIST, "HTTP_GET");
    }

    private String playlistPostAuthority() {
        return apiAuthority(Target.API_CORE_PLAYLIST, "HTTP_POST");
    }

    private String playlistDeleteAuthority() {
        return apiAuthority(Target.API_CORE_PLAYLIST, "HTTP_DELETE");
    }

    private String masterAuthority() {
        return AuthorityType.ALL.name() + SecurityConst.AUTHORITY_DIVIDE + Target.ALL
            + SecurityConst.AUTHORITY_DIVIDE + "*";
    }

    private EpisodeListEntity playlist(UUID ownerId, String name) {
        EpisodeListEntity entity = EpisodeListEntity.builder()
            .name(name).description("").nsfw(false).build();
        entity.setId(UuidV7Utils.generateUuid());
        entity.setCreateUid(ownerId);
        return entity;
    }

    private void assertDenied(SubsonicResponseBody body) {
        assertThat(body.getStatus()).isEqualTo("failed");
        assertThat(body.getError()).isNotNull();
        assertThat(body.getError().getCode())
            .isEqualTo(SubsonicAuthorization.NOT_AUTHORIZED_CODE);
    }

    @Test
    void getPlaylists_nonMaster_shouldOnlyQueryOwnPlaylistsAndUseRealOwner() {
        EpisodeListEntity own = playlist(USER_ID, "mine");
        when(episodeListRepository.findAllByCreateUid(USER_ID)).thenReturn(Flux.just(own));

        SubsonicResponseBody body = subsonicService.getPlaylists(
            context(USER_ID, USERNAME, playlistGetAuthority())).block();

        assertThat(body.getStatus()).isEqualTo("ok");
        assertThat(body.getPlaylists().getPlaylist()).hasSize(1);
        assertThat(body.getPlaylists().getPlaylist().get(0).getName()).isEqualTo("mine");
        assertThat(body.getPlaylists().getPlaylist().get(0).getOwner()).isEqualTo(USERNAME);
        verify(episodeListRepository, never()).findAll();
    }

    @Test
    void getPlaylists_master_shouldReturnAllPlaylistsWithActualOwner() {
        EpisodeListEntity mine = playlist(USER_ID, "mine");
        EpisodeListEntity his = playlist(OTHER_ID, "his");
        EpisodeListEntity legacy = playlist(null, "legacy");
        when(episodeListRepository.findAll()).thenReturn(Flux.just(mine, his, legacy));
        UserEntity other = UserEntity.builder().username("alice").build();
        other.setId(OTHER_ID);
        when(userRepository.findById(OTHER_ID)).thenReturn(Mono.just(other));

        SubsonicResponseBody body = subsonicService.getPlaylists(
            context(USER_ID, "admin", masterAuthority())).block();

        assertThat(body.getStatus()).isEqualTo("ok");
        assertThat(body.getPlaylists().getPlaylist())
            .extracting(p -> p.getOwner())
            .containsExactly("admin", "alice", "admin");
        verify(episodeListRepository, never()).findAllByCreateUid(any());
    }

    @Test
    void getPlaylist_notOwner_shouldReturnCode50WithoutLoadingSongs() {
        EpisodeListEntity his = playlist(OTHER_ID, "his");
        when(episodeListRepository.findById(his.getId())).thenReturn(Mono.just(his));

        SubsonicResponseBody body = subsonicService.getPlaylist(
            context(USER_ID, USERNAME, playlistGetAuthority()), his.getId().toString()).block();

        assertDenied(body);
        verifyNoInteractions(episodeListEpisodeRepository);
    }

    @Test
    void getPlaylist_legacyPlaylistWithoutOwner_shouldBeDeniedForNonMaster() {
        EpisodeListEntity legacy = playlist(null, "legacy");
        when(episodeListRepository.findById(legacy.getId())).thenReturn(Mono.just(legacy));

        SubsonicResponseBody body = subsonicService.getPlaylist(
            context(USER_ID, USERNAME, playlistGetAuthority()),
            legacy.getId().toString()).block();

        assertDenied(body);
        verifyNoInteractions(episodeListEpisodeRepository);
    }

    @Test
    void getPlaylist_owner_shouldReturnPlaylistWithRealOwner() {
        EpisodeListEntity own = playlist(USER_ID, "mine");
        when(episodeListRepository.findById(own.getId())).thenReturn(Mono.just(own));
        when(episodeListEpisodeRepository.findAllByEpisodeListId(own.getId()))
            .thenReturn(Flux.empty());

        SubsonicResponseBody body = subsonicService.getPlaylist(
            context(USER_ID, USERNAME, playlistGetAuthority()), own.getId().toString()).block();

        assertThat(body.getStatus()).isEqualTo("ok");
        assertThat(body.getPlaylist().getName()).isEqualTo("mine");
        assertThat(body.getPlaylist().getOwner()).isEqualTo(USERNAME);
    }

    @Test
    void createPlaylist_new_shouldSetCreateUidAndUpdateUid() {
        when(episodeListRepository.save(any(EpisodeListEntity.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        SubsonicResponseBody body = subsonicService.createPlaylist(
            context(USER_ID, USERNAME, playlistPostAuthority()),
            "", "new playlist", List.of()).block();

        assertThat(body.getStatus()).isEqualTo("ok");
        ArgumentCaptor<EpisodeListEntity> captor = ArgumentCaptor.forClass(
            EpisodeListEntity.class);
        verify(episodeListRepository).save(captor.capture());
        assertThat(captor.getValue().getCreateUid()).isEqualTo(USER_ID);
        assertThat(captor.getValue().getUpdateUid()).isEqualTo(USER_ID);
        assertThat(captor.getValue().getName()).isEqualTo("new playlist");
    }

    @Test
    void createPlaylist_updateNotOwner_shouldReturnCode50AndNotModifyPlaylist() {
        EpisodeListEntity his = playlist(OTHER_ID, "his");
        when(episodeListRepository.findById(his.getId())).thenReturn(Mono.just(his));

        SubsonicResponseBody body = subsonicService.createPlaylist(
            context(USER_ID, USERNAME, playlistPostAuthority()),
            his.getId().toString(), "hacked", List.of()).block();

        assertDenied(body);
        assertThat(his.getName()).isEqualTo("his");
        verify(episodeListRepository, never()).save(any(EpisodeListEntity.class));
        verifyNoInteractions(episodeListEpisodeRepository);
    }

    @Test
    void createPlaylist_updateLegacyPlaylist_shouldBeDeniedForNonMaster() {
        EpisodeListEntity legacy = playlist(null, "legacy");
        when(episodeListRepository.findById(legacy.getId())).thenReturn(Mono.just(legacy));

        SubsonicResponseBody body = subsonicService.createPlaylist(
            context(USER_ID, USERNAME, playlistPostAuthority()),
            legacy.getId().toString(), "hacked", List.of()).block();

        assertDenied(body);
        assertThat(legacy.getName()).isEqualTo("legacy");
        verify(episodeListRepository, never()).save(any(EpisodeListEntity.class));
    }

    @Test
    void createPlaylist_updateNotExists_shouldReturnCode70() {
        UUID missingId = UuidV7Utils.generateUuid();
        when(episodeListRepository.findById(missingId)).thenReturn(Mono.empty());

        SubsonicResponseBody body = subsonicService.createPlaylist(
            context(USER_ID, USERNAME, playlistPostAuthority()),
            missingId.toString(), "name", List.of()).block();

        assertThat(body.getStatus()).isEqualTo("failed");
        assertThat(body.getError().getCode()).isEqualTo(70);
        verify(episodeListRepository, never()).save(any(EpisodeListEntity.class));
    }

    @Test
    void createPlaylist_updateOwner_shouldRenameAndKeepCreateUid() {
        EpisodeListEntity own = playlist(USER_ID, "old");
        when(episodeListRepository.findById(own.getId())).thenReturn(Mono.just(own));
        when(episodeListRepository.save(any(EpisodeListEntity.class)))
            .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        SubsonicResponseBody body = subsonicService.createPlaylist(
            context(USER_ID, USERNAME, playlistPostAuthority()),
            own.getId().toString(), "renamed", List.of()).block();

        assertThat(body.getStatus()).isEqualTo("ok");
        assertThat(own.getName()).isEqualTo("renamed");
        assertThat(own.getCreateUid()).isEqualTo(USER_ID);
        assertThat(own.getUpdateUid()).isEqualTo(USER_ID);
        verify(episodeListRepository).save(own);
    }

    @Test
    void deletePlaylist_notOwner_shouldReturnCode50AndNotDelete() {
        EpisodeListEntity his = playlist(OTHER_ID, "his");
        when(episodeListRepository.findById(his.getId())).thenReturn(Mono.just(his));

        SubsonicResponseBody body = subsonicService.deletePlaylist(
            context(USER_ID, USERNAME, playlistDeleteAuthority()),
            his.getId().toString()).block();

        assertDenied(body);
        verify(episodeListRepository, never()).deleteById(his.getId());
    }

    @Test
    void deletePlaylist_legacyPlaylist_shouldBeDeniedForNonMaster() {
        EpisodeListEntity legacy = playlist(null, "legacy");
        when(episodeListRepository.findById(legacy.getId())).thenReturn(Mono.just(legacy));

        SubsonicResponseBody body = subsonicService.deletePlaylist(
            context(USER_ID, USERNAME, playlistDeleteAuthority()),
            legacy.getId().toString()).block();

        assertDenied(body);
        verify(episodeListRepository, never()).deleteById(legacy.getId());
    }

    @Test
    void deletePlaylist_owner_shouldDeleteAndReturnOk() {
        EpisodeListEntity own = playlist(USER_ID, "mine");
        when(episodeListRepository.findById(own.getId())).thenReturn(Mono.just(own));
        when(episodeListRepository.deleteById(own.getId())).thenReturn(Mono.empty());

        SubsonicResponseBody body = subsonicService.deletePlaylist(
            context(USER_ID, USERNAME, playlistDeleteAuthority()),
            own.getId().toString()).block();

        assertThat(body.getStatus()).isEqualTo("ok");
        verify(episodeListRepository).deleteById(own.getId());
    }

    @Test
    void deletePlaylist_master_shouldDeleteOthersPlaylist() {
        EpisodeListEntity his = playlist(OTHER_ID, "his");
        when(episodeListRepository.findById(his.getId())).thenReturn(Mono.just(his));
        when(episodeListRepository.deleteById(his.getId())).thenReturn(Mono.empty());

        SubsonicResponseBody body = subsonicService.deletePlaylist(
            context(USER_ID, "admin", masterAuthority()), his.getId().toString()).block();

        assertThat(body.getStatus()).isEqualTo("ok");
        verify(episodeListRepository).deleteById(his.getId());
    }

    @Test
    void deletePlaylist_notExists_shouldReturnCode70() {
        UUID missingId = UuidV7Utils.generateUuid();
        when(episodeListRepository.findById(missingId)).thenReturn(Mono.empty());

        SubsonicResponseBody body = subsonicService.deletePlaylist(
            context(USER_ID, USERNAME, playlistDeleteAuthority()),
            missingId.toString()).block();

        assertThat(body.getStatus()).isEqualTo("failed");
        assertThat(body.getError().getCode()).isEqualTo(70);
        verify(episodeListRepository, never()).deleteById(missingId);
    }
}

