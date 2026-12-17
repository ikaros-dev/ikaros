package run.ikaros.server.core.authority;

import java.lang.reflect.Field;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.ReflectionUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.api.store.enums.AuthorityType;
import run.ikaros.server.store.entity.AuthorityEntity;

@Slf4j
@Component
public class AuthorityInitializer {
    private final AuthorityService authorityService;

    public AuthorityInitializer(AuthorityService authorityService) {
        this.authorityService = authorityService;
    }

    /**
     * init security authorities.
     *
     * @see run.ikaros.api.constant.SecurityConst
     */
    @EventListener(ApplicationReadyEvent.class)
    public Mono<Void> initialize() {
        return initAuthorities();
    }

    private Mono<Void> initAuthorities() {
        Class<SecurityConst.Authorization.Target> targetClass =
            SecurityConst.Authorization.Target.class;
        return Flux.fromArray(targetClass.getFields())
            .flatMap(this::saveAuthoritiesWithTarget)
            .then();
    }

    private Mono<Void> saveAuthoritiesWithTarget(Field tarField) {
        String tarFieldName = tarField.getName();
        AuthorityType authorityType = AuthorityType.OTHERS;
        if (tarFieldName.equalsIgnoreCase("ALL")) {
            authorityType = AuthorityType.ALL;
        }

        if (tarFieldName.startsWith("API") && !tarFieldName.startsWith("APIS")) {
            authorityType = AuthorityType.API;
        }
        if (tarFieldName.startsWith("APIS")) {
            authorityType = AuthorityType.APIS;
        }
        if (tarFieldName.startsWith("MENU")) {
            authorityType = AuthorityType.MENU;
        }
        if (tarFieldName.startsWith("URL")) {
            authorityType = AuthorityType.URL;
        }

        final String tarFieldValue = String.valueOf(ReflectionUtils.getField(tarField, null));
        // 跳过 API 根前缀，避免其被持久化为可授予权限而放行整个 API 路径
        if (SecurityConst.Authorization.Target.API_PREFIX.equals(tarFieldValue)) {
            log.debug("Skip api prefix target [{}] for it can grant the whole api.", tarFieldValue);
            return Mono.empty();
        }

        final AuthorityType type = authorityType;
        Class<SecurityConst.Authorization.Authority> authorityClass =
            SecurityConst.Authorization.Authority.class;
        return Flux.fromArray(authorityClass.getFields())
            .map(authField -> AuthorityEntity.builder()
                .allow(true)
                .type(type)
                .authority(String.valueOf(ReflectionUtils.getField(authField, null)))
                .target(tarFieldValue)
                .build())
            .map(authorityEntity -> {
                authorityEntity.setId(UuidV7Utils.generateUuid());
                return authorityEntity;
            })
            .flatMap(authorityService::saveEntity)
            .then()
            ;
    }
}
