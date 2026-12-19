package run.ikaros.server.security.auditing;

import java.util.UUID;
import org.springframework.data.domain.ReactiveAuditorAware;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import run.ikaros.server.store.entity.BaseEntity;
import run.ikaros.server.store.repository.UserRepository;

/**
 * 基于当前登录用户的 R2DBC 审计人提供器.
 * 为 Spring Data R2DBC 审计提供创建者/更新者 ID；未认证或匿名请求返回空，
 * 此时审计回调不会写入审计字段，也不会覆盖业务代码显式设置的值.
 */
@Component
public class IkarosAuditorAware implements ReactiveAuditorAware<UUID> {

    /**
     * 用户仓储，用于把认证用户名解析为用户 ID.
     */
    private final UserRepository userRepository;

    public IkarosAuditorAware(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public Mono<UUID> getCurrentAuditor() {
        return ReactiveSecurityContextHolder.getContext()
            .mapNotNull(SecurityContext::getAuthentication)
            .filter(authentication -> authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken))
            .map(Authentication::getName)
            .flatMap(username -> userRepository
                .findByUsernameAndEnableAndDeleteStatus(username, true, false))
            .map(BaseEntity::getId);
    }
}
