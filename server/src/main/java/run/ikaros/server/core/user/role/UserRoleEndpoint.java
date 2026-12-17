package run.ikaros.server.core.user.role;

import static org.springdoc.core.fn.builders.apiresponse.Builder.responseBuilder;
import static org.springdoc.core.fn.builders.parameter.Builder.parameterBuilder;

import io.swagger.v3.oas.annotations.enums.ParameterIn;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springdoc.core.fn.builders.requestbody.Builder;
import org.springdoc.webflux.core.fn.SpringdocRouteBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import run.ikaros.api.constant.OpenApiConst;
import run.ikaros.api.core.role.Role;
import run.ikaros.api.core.user.UserRoleReqParams;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.server.core.user.UserService;
import run.ikaros.server.endpoint.CoreEndpoint;
import run.ikaros.server.security.authorization.MasterAuthorityChecker;

/**
 * 用户角色接口，用户角色的授予与回收仅允许 MASTER 调用，查询用户角色仅允许 MASTER 或本人调用。
 */
@Slf4j
@Component
public class UserRoleEndpoint implements CoreEndpoint {
    private final UserRoleService userRoleService;
    private final UserService userService;

    /**
     * 构造器。
     *
     * @param userRoleService 用户角色服务
     * @param userService     用户服务，用于校验当前登录用户
     */
    public UserRoleEndpoint(UserRoleService userRoleService, UserService userService) {
        this.userRoleService = userRoleService;
        this.userService = userService;
    }

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        var tag = OpenApiConst.CORE_VERSION + "/user/role";
        return SpringdocRouteBuilder.route()

            .POST("/user/roles", this::addUserRoles,
                builder -> builder.operationId("AddUserRoles")
                    .tag(tag).description("Add user roles, only MASTER can.")
                    .requestBody(Builder.requestBodyBuilder()
                        .implementation(UserRoleReqParams.class))
                    .response(responseBuilder()
                        .implementationArray(Role.class)))

            .DELETE("/user/role", this::deleteUserRoles,
                builder -> builder.operationId("DeleteUserRoles")
                    .tag(tag).description("Delete user roles, only MASTER can.")
                    .requestBody(Builder.requestBodyBuilder()
                        .implementation(UserRoleReqParams.class)))

            .GET("/user/role/userId/{userId}", this::getRolesForUser,
                builder -> builder.operationId("getRolesForUser")
                    .tag(tag).description("Get roles for user, only MASTER or self can.")
                    .parameter(parameterBuilder()
                        .name("userId").required(true).in(ParameterIn.PATH))
                    .response(responseBuilder()
                        .implementationArray(Role.class)))

            .build();
    }

    Mono<ServerResponse> addUserRoles(ServerRequest serverRequest) {
        return MasterAuthorityChecker.currentAuthentication()
            .flatMap(authentication -> {
                if (!MasterAuthorityChecker.isMaster(authentication)) {
                    return forbidden();
                }
                return serverRequest.bodyToMono(UserRoleReqParams.class)
                    .filter(UserRoleEndpoint::isValidParams)
                    .flatMap(params -> userRoleService.addUserRoles(
                            params.getUserId(), params.getRoleIds())
                        .collectList()
                        .flatMap(roles -> ServerResponse.ok().bodyValue(roles)))
                    .switchIfEmpty(badRequest());
            });
    }

    Mono<ServerResponse> deleteUserRoles(ServerRequest serverRequest) {
        return MasterAuthorityChecker.currentAuthentication()
            .flatMap(authentication -> {
                if (!MasterAuthorityChecker.isMaster(authentication)) {
                    return forbidden();
                }
                return serverRequest.bodyToMono(UserRoleReqParams.class)
                    .filter(UserRoleEndpoint::isValidParams)
                    .flatMap(params -> userRoleService.deleteUserRoles(
                            params.getUserId(), params.getRoleIds())
                        .then(ServerResponse.ok().build()))
                    .switchIfEmpty(badRequest());
            });
    }

    Mono<ServerResponse> getRolesForUser(ServerRequest serverRequest) {
        final UUID userId = UuidV7Utils.fromString(serverRequest.pathVariable("userId"));
        if (userId == null) {
            return badRequest();
        }
        return MasterAuthorityChecker.currentAuthentication()
            .flatMap(authentication -> {
                if (MasterAuthorityChecker.isMaster(authentication)) {
                    return rolesForUser(userId);
                }
                return isCurrentUser(authentication, userId)
                    .flatMap(self -> self ? rolesForUser(userId) : forbidden());
            });
    }

    private Mono<ServerResponse> rolesForUser(UUID userId) {
        return userRoleService.getRolesForUser(userId)
            .collectList()
            .flatMap(roles -> ServerResponse.ok().bodyValue(roles));
    }

    /**
     * 判断目标用户是否为当前登录用户。
     *
     * @param authentication 当前登录认证信息
     * @param userId         目标用户标识
     * @return true 表示目标用户就是当前登录用户
     */
    private Mono<Boolean> isCurrentUser(Authentication authentication, UUID userId) {
        final String username = resolveUsername(authentication);
        if (!StringUtils.hasText(username)) {
            return Mono.just(false);
        }
        return userService.getUserByUsername(username)
            .map(user -> user.entity().getId())
            .filter(Objects::nonNull)
            .map(id -> id.equals(userId))
            .defaultIfEmpty(false)
            .onErrorResume(e -> Mono.just(false));
    }

    private static String resolveUsername(Authentication authentication) {
        Object principal = authentication.getPrincipal();
        if (principal instanceof UserDetails userDetails) {
            return userDetails.getUsername();
        }
        return authentication.getName();
    }

    private static boolean isValidParams(UserRoleReqParams params) {
        if (params == null || params.getUserId() == null || params.getRoleIds() == null
            || params.getRoleIds().length == 0) {
            return false;
        }
        for (UUID roleId : params.getRoleIds()) {
            if (roleId == null) {
                return false;
            }
        }
        return true;
    }

    private static Mono<ServerResponse> forbidden() {
        return ServerResponse.status(HttpStatus.FORBIDDEN).build();
    }

    private static Mono<ServerResponse> badRequest() {
        return ServerResponse.badRequest().build();
    }
}
