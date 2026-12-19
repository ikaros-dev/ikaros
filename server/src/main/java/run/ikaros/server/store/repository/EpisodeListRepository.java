package run.ikaros.server.store.repository;

import java.util.UUID;
import reactor.core.publisher.Flux;
import run.ikaros.server.store.entity.EpisodeListEntity;

public interface EpisodeListRepository extends BaseRepository<EpisodeListEntity> {
    /**
     * 查询指定创建者拥有的全部歌单.
     *
     * @param createUid 创建者用户 ID
     * @return 该用户创建的歌单
     */
    Flux<EpisodeListEntity> findAllByCreateUid(UUID createUid);
}
