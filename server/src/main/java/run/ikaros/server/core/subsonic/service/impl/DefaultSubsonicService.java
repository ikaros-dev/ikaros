package run.ikaros.server.core.subsonic.service.impl;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.ikaros.api.core.music.Music;
import run.ikaros.api.core.music.Song;
import run.ikaros.api.core.subject.Episode;
import run.ikaros.api.core.subject.EpisodeResource;
import run.ikaros.api.core.subsonic.SubsonicResponse;
import run.ikaros.api.core.subsonic.SubsonicResponse.AlbumChild;
import run.ikaros.api.core.subsonic.SubsonicResponse.AlbumList;
import run.ikaros.api.core.subsonic.SubsonicResponse.AlbumWithSongs;
import run.ikaros.api.core.subsonic.SubsonicResponse.ArtistChild;
import run.ikaros.api.core.subsonic.SubsonicResponse.ArtistIndex;
import run.ikaros.api.core.subsonic.SubsonicResponse.Artists;
import run.ikaros.api.core.subsonic.SubsonicResponse.PlaylistChild;
import run.ikaros.api.core.subsonic.SubsonicResponse.PlaylistWithSongs;
import run.ikaros.api.core.subsonic.SubsonicResponse.SearchResult;
import run.ikaros.api.core.subsonic.SubsonicResponse.SongChild;
import run.ikaros.api.core.subsonic.SubsonicResponse.SubsonicResponseBody;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.api.store.enums.SubjectType;
import run.ikaros.server.core.attachment.service.AttachmentService;
import run.ikaros.server.core.episode.EpisodeService;
import run.ikaros.server.core.music.service.MusicService;
import run.ikaros.server.core.subject.service.SubjectService;
import run.ikaros.server.core.subsonic.SubsonicAuthenticationException;
import run.ikaros.server.core.subsonic.SubsonicAuthorization;
import run.ikaros.server.core.subsonic.SubsonicContext;
import run.ikaros.server.core.subsonic.service.SubsonicService;
import run.ikaros.server.core.user.UserService;
import run.ikaros.server.security.authorization.AuthorityMatcher;
import run.ikaros.server.store.entity.EpisodeListEntity;
import run.ikaros.server.store.entity.EpisodeListEpisodeEntity;
import run.ikaros.server.store.repository.EpisodeListEpisodeRepository;
import run.ikaros.server.store.repository.EpisodeListRepository;
import run.ikaros.server.store.repository.SubjectRepository;
import run.ikaros.server.store.repository.UserRepository;

/**
 * Subsonic API 默认服务实现.
 * 对接 SubjectService / EpisodeService / AttachmentService / EpisodeList 等现有模块.
 *
 * @author Nekoli
 */
@Slf4j
@Service
public class DefaultSubsonicService implements SubsonicService {

    private static final String API_VERSION = "1.16.0";
    private static final String SERVER_TYPE = "ikaros";
    private static final String SERVER_VERSION = "1.2.1";
    /**
     * Subsonic 客户端对明文密码做十六进制编码时使用的前缀.
     */
    private static final String ENC_PASSWORD_PREFIX = "enc:";

    private final MusicService musicService;
    private final SubjectService subjectService;
    private final SubjectRepository subjectRepository;
    private final EpisodeService episodeService;
    private final AttachmentService attachmentService;
    private final EpisodeListRepository episodeListRepository;
    private final EpisodeListEpisodeRepository episodeListEpisodeRepository;
    /**
     * 用户仓储，认证时用于按用户名查询启用且未删除的用户.
     */
    private final UserRepository userRepository;
    /**
     * 密码编码器，认证时用于比对数据库中保存的 bcrypt 密码.
     */
    private final PasswordEncoder passwordEncoder;
    /**
     * 用户详情服务，认证成功后加载用户持有的权限用于接口授权与歌单归属判断.
     */
    private final ReactiveUserDetailsService userDetailsService;

    public DefaultSubsonicService(MusicService musicService,
                                  SubjectService subjectService,
                                  SubjectRepository subjectRepository,
                                  EpisodeService episodeService,
                                  AttachmentService attachmentService,
                                  EpisodeListRepository episodeListRepository,
                                  EpisodeListEpisodeRepository episodeListEpisodeRepository,
                                  UserRepository userRepository,
                                  PasswordEncoder passwordEncoder,
                                  ReactiveUserDetailsService userDetailsService) {
        this.musicService = musicService;
        this.subjectService = subjectService;
        this.subjectRepository = subjectRepository;
        this.episodeService = episodeService;
        this.attachmentService = attachmentService;
        this.episodeListRepository = episodeListRepository;
        this.episodeListEpisodeRepository = episodeListEpisodeRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.userDetailsService = userDetailsService;
    }

    // ========== 基础方法 ==========

    private SubsonicResponseBody ok() {
        return SubsonicResponseBody.builder()
            .status("ok").version(API_VERSION)
            .type(SERVER_TYPE).serverVersion(SERVER_VERSION)
            .build();
    }

    private SubsonicResponseBody err(int code, String message) {
        return SubsonicResponseBody.builder()
            .status("failed").version(API_VERSION)
            .type(SERVER_TYPE).serverVersion(SERVER_VERSION)
            .error(SubsonicResponse.Error.builder()
                .code(code).message(message).build())
            .build();
    }

    @Override
    public Mono<SubsonicContext> authenticate(String username, String password,
                                              String token, String salt,
                                              boolean secureTransport) {
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)) {
            return Mono.error(new SubsonicAuthenticationException());
        }
        // Subsonic 的 token/salt 认证需要服务端保存明文或 MD5 密码来校验 md5(password + salt)，
        // 本系统只保存 bcrypt 密码，无法按该协议计算令牌，因此明确拒绝，避免降级为弱校验.
        if (StringUtils.hasText(token) || StringUtils.hasText(salt)) {
            return Mono.error(new SubsonicAuthenticationException());
        }
        // 明文密码与 enc: 编码密码都等同于传输明文凭据，只允许在安全传输下使用.
        if (!secureTransport) {
            return Mono.error(new SubsonicAuthenticationException());
        }
        String rawPassword = decodePassword(password);
        if (rawPassword == null) {
            return Mono.error(new SubsonicAuthenticationException());
        }
        return userRepository.findByUsernameAndEnableAndDeleteStatus(username, true, false)
            .switchIfEmpty(Mono.error(SubsonicAuthenticationException::new))
            .flatMap(userEntity -> {
                if (!passwordMatches(rawPassword, userEntity.getPassword())) {
                    return Mono.error(new SubsonicAuthenticationException());
                }
                // 认证通过后加载用户权限，供后续按方法授权和歌单归属判断使用
                return userDetailsService.findByUsername(username)
                    .map(userDetails -> SubsonicContext.builder()
                        .userId(userEntity.getId())
                        .username(username)
                        .authenticated(true)
                        .authorities(userDetails.getAuthorities().stream()
                            .map(GrantedAuthority::getAuthority)
                            .collect(Collectors.toUnmodifiableSet()))
                        .build())
                    .switchIfEmpty(Mono.error(SubsonicAuthenticationException::new));
            });
    }

    @Override
    public Mono<SubsonicResponseBody> ping() {
        return Mono.just(ok());
    }

    // ========== 艺术家 ==========

    @Override
    public Mono<SubsonicResponseBody> getArtists() {
        return subjectRepository.findAllByType(SubjectType.MUSIC, null)
            .collectList()
            .map(subjects -> {
                List<ArtistIndex> indexes = new ArrayList<>();
                // 将音乐专辑作为 Artist 返回
                List<ArtistChild> artists = subjects.stream().map(sub -> {
                    // 取名称首字符作为索引分组
                    String name = sub.getNameCn() != null ? sub.getNameCn() : sub.getName();
                    return ArtistChild.builder()
                        .id(sub.getId().toString())
                        .name(name)
                        .albumCount(1)
                        .coverArt("al-" + sub.getId())
                        .build();
                }).toList();

                // 按首字母分组
                var groups = new java.util.LinkedHashMap<String, List<ArtistChild>>();
                for (ArtistChild a : artists) {
                    String key = a.getName().substring(0, 1).toUpperCase();
                    if (!key.matches("[A-Z]")) {
                        key = "#";
                    }
                    groups.computeIfAbsent(key, k -> new ArrayList<>()).add(a);
                }
                groups.forEach((letter, list) ->
                    indexes.add(ArtistIndex.builder().name(letter).artist(list).build()));

                return ok().toBuilder()
                    .artists(Artists.builder().index(indexes).build())
                    .build();
            });
    }

    @Override
    public Mono<SubsonicResponseBody> getArtist(String artistId) {
        UUID id = UuidV7Utils.fromString(artistId);
        return subjectService.findById(id)
            .flatMap(subject -> {
                String name = subject.getNameCn() != null ? subject.getNameCn() : subject.getName();
                // 获取该专辑下的歌曲数
                return episodeService.countBySubjectId(id)
                    .map(count -> {
                        int songCount = count.intValue();
                        return ok().toBuilder()
                            .artist(SubsonicResponse.Artist.builder()
                                .id(id.toString())
                                .name(name)
                                .albumCount(1)
                                .coverArt("al-" + id)
                                .album(List.of(AlbumChild.builder()
                                    .id(id.toString())
                                    .name(name)
                                    .coverArt("al-" + id)
                                    .songCount(songCount)
                                    .artist(name)
                                    .parent(id.toString())
                                    .build()))
                                .build())
                            .build();
                    });
            })
            .switchIfEmpty(Mono.just(err(70, "未找到艺术家: " + artistId)));
    }

    // ========== 专辑 ==========

    @Override
    public Mono<SubsonicResponseBody> getAlbum(String albumId) {
        UUID id = UuidV7Utils.fromString(albumId);
        Mono<Music> albumMono = musicService.findAlbumById(id);
        Mono<List<Song>> songsMono = musicService.listSongs(id).collectList();

        return Mono.zip(albumMono, songsMono)
            .flatMap(tuple -> {
                Music album = tuple.getT1();
                List<Song> songs = tuple.getT2();
                String name = album.getNameCn() != null ? album.getNameCn() : album.getName();
                String artist = album.getName();
                List<SongChild> songChildren = songs.stream().map(this::toSongChild).toList();
                long totalDuration = songs.stream()
                    .mapToLong(s -> s.getDuration() != null ? s.getDuration() : 0).sum();

                return Mono.just(ok().toBuilder()
                    .album(AlbumWithSongs.builder()
                        .id(album.getId().toString())
                        .name(name)
                        .artist(artist)
                        .coverArt("al-" + album.getId())
                        .songCount(songs.size())
                        .duration(formatDuration(totalDuration))
                        .created(album.getAirTime() != null
                            ? album.getAirTime().format(DateTimeFormatter.ISO_LOCAL_DATE)
                            : null)
                        .parent(album.getId().toString())
                        .song(songChildren)
                        .build())
                    .build());
            })
            .switchIfEmpty(Mono.just(err(70, "未找到专辑: " + albumId)));
    }

    // ========== 歌曲 ==========

    @Override
    public Mono<SubsonicResponseBody> getSong(String songId) {
        UUID id = UuidV7Utils.fromString(songId);
        return episodeService.findById(id)
            .flatMap(episode -> {
                SongChild song = toSongChild(episode);
                if (episode.getSubjectId() != null) {
                    // 获取专辑名
                    return subjectService.findById(episode.getSubjectId())
                        .map(subject -> {
                            song.setAlbum(subject.getNameCn() != null
                                ? subject.getNameCn() : subject.getName());
                            song.setArtist(subject.getName());
                            song.setAlbumId(subject.getId().toString());
                            return ok().toBuilder().song(song).build();
                        })
                        .switchIfEmpty(Mono.just(ok().toBuilder().song(song).build()));
                }
                return Mono.just(ok().toBuilder().song(song).build());
            })
            .switchIfEmpty(Mono.just(err(70, "未找到歌曲: " + songId)));
    }

    // ========== 专辑列表 ==========

    @Override
    public Mono<SubsonicResponseBody> getAlbumList2(String type, int size, int offset) {
        int page = (offset / Math.max(size, 1)) + 1;
        return musicService.listAlbums(page, size)
            .flatMap(wrap -> {
                List<AlbumChild> albums = wrap.getItems().stream()
                    .map(music -> AlbumChild.builder()
                        .id(music.getId().toString())
                        .name(music.getNameCn() != null ? music.getNameCn() : music.getName())
                        .artist(music.getName())
                        .coverArt("al-" + music.getId())
                        .songCount(music.getSongCount() != null
                            ? music.getSongCount().intValue() : 0)
                        .created(music.getAirTime() != null
                            ? music.getAirTime().format(DateTimeFormatter.ISO_LOCAL_DATE)
                            : null)
                        .parent(music.getId().toString())
                        .build())
                    .toList();
                return Mono.just(ok().toBuilder()
                    .albumList(AlbumList.builder().album(albums).build())
                    .build());
            });
    }

    // ========== 搜索 ==========

    @Override
    public Mono<SubsonicResponseBody> search2(String query, int artistCount,
                                              int albumCount, int songCount) {
        return musicService.searchAlbums(query, 1, albumCount)
            .flatMap(wrap -> {
                List<AlbumChild> albums = wrap.getItems().stream()
                    .map(music -> AlbumChild.builder()
                        .id(music.getId().toString())
                        .name(music.getNameCn() != null ? music.getNameCn() : music.getName())
                        .artist(music.getName())
                        .coverArt("al-" + music.getId())
                        .songCount(music.getSongCount() != null
                            ? music.getSongCount().intValue() : 0)
                        .parent(music.getId().toString())
                        .build())
                    .toList();
                return Mono.just(ok().toBuilder()
                    .searchResult(SearchResult.builder()
                        .artist(List.of())
                        .album(albums)
                        .song(List.of())
                        .build())
                    .build());
            });
    }

    // ========== 音频流 ==========

    @Override
    public Mono<Resource> stream(String songId) {
        UUID id = UuidV7Utils.fromString(songId);
        return episodeService.findResourcesById(id)
            .next()
            .flatMap(res -> attachmentService.getStreamById(res.getAttachmentId()))
            .flatMap(streamVo -> streamVo.getDataBufferFlux()
                .collectList()
                .map(bufs -> {
                    var os = new java.io.ByteArrayOutputStream();
                    bufs.forEach(buf -> {
                        byte[] b = new byte[buf.readableByteCount()];
                        buf.read(b);
                        try {
                            os.write(b);
                        } catch (Exception expected) { }
                    });
                    return (Resource) new org.springframework.core.io.ByteArrayResource(
                        os.toByteArray());
                }));
    }

    // ========== 封面 ==========

    @Override
    public Mono<Resource> getCoverArt(String albumId, int size) {
        // albumId 格式: "al-{uuid}" 或直接 uuid
        String rawId = albumId.startsWith("al-") ? albumId.substring(3) : albumId;
        UUID id = UuidV7Utils.fromString(rawId);
        return subjectService.findById(id)
            .flatMap(subject -> {
                if (!StringUtils.hasText(subject.getCover())) {
                    return Mono.error(new RuntimeException("该专辑无封面"));
                }
                try {
                    URI uri = URI.create(subject.getCover());
                    return Mono.just((Resource) new UrlResource(uri));
                } catch (Exception e) {
                    return Mono.error(new RuntimeException(
                        "无法读取封面: " + e.getMessage()));
                }
            });
    }

    // ========== 歌单 ==========

    @Override
    public Mono<SubsonicResponseBody> getPlaylists(SubsonicContext ctx) {
        Flux<EpisodeListEntity> lists = isMaster(ctx)
            ? episodeListRepository.findAll()
            : episodeListRepository.findAllByCreateUid(ctx.getUserId());
        return lists.concatMap(list -> toPlaylistChild(ctx, list))
            .collectList()
            .map(playlists -> ok().toBuilder()
                .playlists(SubsonicResponse.Playlists.builder()
                    .playlist(playlists).build())
                .build());
    }

    /**
     * 把歌单实体转换为 Subsonic 歌单摘要，owner 使用真实的创建者用户名.
     *
     * @param ctx  Subsonic 认证上下文
     * @param list 歌单实体
     * @return Subsonic 歌单摘要
     */
    private Mono<PlaylistChild> toPlaylistChild(SubsonicContext ctx, EpisodeListEntity list) {
        return resolveOwnerName(ctx, list).map(owner -> PlaylistChild.builder()
            .id(list.getId().toString())
            .name(list.getName())
            .comment(list.getDescription())
            .songCount(0)
            .owner(owner)
            .isPublic(!Boolean.TRUE.equals(list.getNsfw()))
            .build());
    }

    @Override
    public Mono<SubsonicResponseBody> getPlaylist(SubsonicContext ctx, String playlistId) {
        UUID id = UuidV7Utils.fromString(playlistId);
        return episodeListRepository.findById(id)
            .flatMap(epList -> {
                if (!canAccessPlaylist(ctx, epList)) {
                    return Mono.just(err(SubsonicAuthorization.NOT_AUTHORIZED_CODE,
                        "无权访问该歌单"));
                }
                return episodeListEpisodeRepository.findAllByEpisodeListId(id)
                    .collectList()
                    .flatMap(episodes -> {
                        // 收集所有歌曲信息
                        List<Mono<SongChild>> songMonos = episodes.stream()
                            .map(ep -> episodeService.findById(ep.getEpisodeId())
                                .map(this::toSongChild)
                                .onErrorResume(e -> Mono.empty()))
                            .toList();
                        return Mono.when(songMonos)
                            .then(Mono.defer(() -> {
                                List<SongChild> songs = songMonos.stream()
                                    .map(Mono::block)
                                    .filter(java.util.Objects::nonNull)
                                    .toList();
                                long duration = songs.stream()
                                    .mapToLong(SongChild::getDuration).sum();
                                return resolveOwnerName(ctx, epList).map(owner ->
                                    ok().toBuilder()
                                        .playlist(PlaylistWithSongs.builder()
                                            .id(epList.getId().toString())
                                            .name(epList.getName())
                                            .comment(epList.getDescription())
                                            .songCount(songs.size())
                                            .duration(formatDuration(duration))
                                            .owner(owner)
                                            .isPublic(!Boolean.TRUE.equals(epList.getNsfw()))
                                            .entry(songs)
                                            .build())
                                        .build());
                            }));
                    });
            })
            .switchIfEmpty(Mono.just(err(70, "未找到歌单: " + playlistId)));
    }

    @Override
    public Mono<SubsonicResponseBody> createPlaylist(SubsonicContext ctx, String playlistId,
                                                     String name,
                                                     List<String> songIds) {
        if (StringUtils.hasText(playlistId)) {
            // 更新已有歌单：仅创建者或 MASTER 可修改
            UUID id = UuidV7Utils.fromString(playlistId);
            return episodeListRepository.findById(id)
                .flatMap(existing -> {
                    if (!canAccessPlaylist(ctx, existing)) {
                        return Mono.just(err(SubsonicAuthorization.NOT_AUTHORIZED_CODE,
                            "无权修改该歌单"));
                    }
                    existing.setName(name);
                    existing.setUpdateUid(ctx.getUserId());
                    return episodeListRepository.save(existing)
                        .flatMap(saved -> updatePlaylistSongs(id, songIds))
                        .then(Mono.just(ok()));
                })
                .switchIfEmpty(Mono.just(err(70, "未找到歌单: " + playlistId)));
        }
        // 新建歌单：记录创建者为归属人
        EpisodeListEntity newList = EpisodeListEntity.builder()
            .name(name)
            .description("")
            .nsfw(false)
            .build();
        newList.setId(UuidV7Utils.generateUuid());
        newList.setCreateUid(ctx.getUserId());
        newList.setUpdateUid(ctx.getUserId());
        return episodeListRepository.save(newList)
            .flatMap(saved -> updatePlaylistSongs(saved.getId(), songIds))
            .then(Mono.just(ok()));
    }

    @Override
    public Mono<SubsonicResponseBody> deletePlaylist(SubsonicContext ctx, String playlistId) {
        UUID id = UuidV7Utils.fromString(playlistId);
        return episodeListRepository.findById(id)
            .flatMap(existing -> {
                if (!canAccessPlaylist(ctx, existing)) {
                    return Mono.just(err(SubsonicAuthorization.NOT_AUTHORIZED_CODE,
                        "无权删除该歌单"));
                }
                return episodeListRepository.deleteById(id)
                    .then(Mono.just(ok()));
            })
            .switchIfEmpty(Mono.just(err(70, "未找到歌单: " + playlistId)));
    }

    // ========== 播放记录 ==========

    @Override
    public Mono<SubsonicResponseBody> scrobble(String songId, long time, boolean submission) {
        // 播放记录后续通过 EpisodeCollection 持久化
        log.debug("Scrobble: songId={}, time={}, submission={}", songId, time, submission);
        return Mono.just(ok());
    }

    // ========== 工具方法 ==========

    private SongChild toSongChild(Episode episode) {
        return SongChild.builder()
            .id(episode.getId().toString())
            .parent(episode.getSubjectId() != null ? episode.getSubjectId().toString() : "")
            .title(episode.getNameCn() != null ? episode.getNameCn() : episode.getName())
            .album("")
            .artist("")
            .track(episode.getSequence() != null ? episode.getSequence().intValue() : 0)
            .duration(0)
            .contentType("audio/mpeg")
            .coverArt(episode.getSubjectId() != null ? "al-" + episode.getSubjectId() : "")
            .isDir(false)
            .year(0)
            .albumId(episode.getSubjectId() != null ? episode.getSubjectId().toString() : "")
            .type("music")
            .build();
    }

    private SongChild toSongChild(Song song) {
        return SongChild.builder()
            .id(song.getId().toString())
            .parent(song.getSubjectId() != null ? song.getSubjectId().toString() : "")
            .title(song.getNameCn() != null ? song.getNameCn() : song.getName())
            .album("")
            .artist("")
            .track(song.getSequence() != null ? song.getSequence().intValue() : 0)
            .duration(song.getDuration() != null ? song.getDuration().intValue() : 0)
            .contentType("audio/mpeg")
            .coverArt(song.getSubjectId() != null ? "al-" + song.getSubjectId() : "")
            .isDir(false)
            .year(0)
            .albumId(song.getSubjectId() != null ? song.getSubjectId().toString() : "")
            .type("music")
            .build();
    }

    private SongChild toSongChildWithAttachment(Episode episode) {
        SongChild song = toSongChild(episode);
        // 尝试获取附件信息
        try {
            EpisodeResource res = episodeService.findResourcesById(episode.getId())
                .next().block();
            if (res != null) {
                song.setId(res.getAttachmentId().toString());
                song.setContentType("audio/mpeg");
                song.setSize(0);
                song.setSuffix("mp3");
                song.setPath(episode.getName());
            }
        } catch (Exception e) {
            // 忽略附件查询异常
        }
        return song;
    }

    private Mono<Void> updatePlaylistSongs(UUID listId, List<String> songIds) {
        if (songIds == null || songIds.isEmpty()) {
            return Mono.empty();
        }
        return episodeListEpisodeRepository.deleteByEpisodeListId(listId)
            .thenMany(episodeListEpisodeRepository.saveAll(songIds.stream()
                .map(sid -> {
                    EpisodeListEpisodeEntity e = new EpisodeListEpisodeEntity();
                    e.setId(UuidV7Utils.generateUuid());
                    e.setEpisodeListId(listId);
                    e.setEpisodeId(UuidV7Utils.fromString(sid));
                    return e;
                }).toList()))
            .then();
    }

    /**
     * 判断认证上下文是否持有 MASTER 全权限.
     *
     * @param ctx Subsonic 认证上下文
     * @return true 表示拥有 MASTER 全权限
     */
    private boolean isMaster(SubsonicContext ctx) {
        return ctx != null && AuthorityMatcher.isMaster(ctx.getAuthorities());
    }

    /**
     * 判断认证用户是否可以访问指定歌单.
     * MASTER 可以访问全部歌单；其他用户只能访问自己创建的歌单，历史无归属歌单仅 MASTER 可访问.
     *
     * @param ctx  Subsonic 认证上下文
     * @param list 歌单实体
     * @return true 表示允许访问
     */
    private boolean canAccessPlaylist(SubsonicContext ctx, EpisodeListEntity list) {
        if (ctx == null || list == null) {
            return false;
        }
        if (isMaster(ctx)) {
            return true;
        }
        return ctx.getUserId() != null && ctx.getUserId().equals(list.getCreateUid());
    }

    /**
     * 解析歌单的创建者用户名，历史无归属歌单沿用原有展示名称 admin.
     *
     * @param ctx  Subsonic 认证上下文
     * @param list 歌单实体
     * @return 歌单 owner 展示名称
     */
    private Mono<String> resolveOwnerName(SubsonicContext ctx, EpisodeListEntity list) {
        UUID creatorId = list.getCreateUid();
        if (creatorId == null) {
            return Mono.just("admin");
        }
        if (creatorId.equals(ctx.getUserId())) {
            return Mono.just(ctx.getUsername());
        }
        return userRepository.findById(creatorId)
            .map(user -> user.getUsername())
            .defaultIfEmpty("admin");
    }

    private String formatDuration(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        return String.format("%02d:%02d:%02d", h, m, s);
    }

    /**
     * 解析 Subsonic 请求参数 p：支持明文与 enc: 十六进制编码，编码非法时返回 null.
     *
     * @param password 请求参数 p 的原始值
     * @return 解码后的明文密码；编码非法或为空时返回 null
     */
    private String decodePassword(String password) {
        if (!password.startsWith(ENC_PASSWORD_PREFIX)) {
            return password;
        }
        try {
            byte[] decoded = HexFormat.of()
                .parseHex(password.substring(ENC_PASSWORD_PREFIX.length()));
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            log.warn("Subsonic 认证失败: enc: 密码编码非法");
            return null;
        }
    }

    /**
     * 使用密码编码器比对明文密码与数据库保存的密码，比对异常时按不匹配处理.
     *
     * @param rawPassword    客户端提交的明文密码
     * @param storedPassword 数据库保存的密码（可能缺少编码前缀）
     * @return 是否匹配
     */
    private boolean passwordMatches(String rawPassword, String storedPassword) {
        if (!StringUtils.hasText(storedPassword)) {
            return false;
        }
        try {
            return passwordEncoder.matches(rawPassword,
                UserService.addEncodingIdPrefixIfNotExists(storedPassword));
        } catch (RuntimeException e) {
            log.warn("Subsonic 认证失败: 密码比对异常: {}", e.getMessage());
            return false;
        }
    }
}
