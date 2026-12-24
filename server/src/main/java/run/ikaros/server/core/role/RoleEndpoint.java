package run.ikaros.server.core.role;

import static org.springdoc.core.fn.builders.apiresponse.Builder.responseBuilder;
import static org.springdoc.core.fn.builders.parameter.Builder.parameterBuilder;
import static org.springdoc.core.fn.builders.requestbody.Builder.requestBodyBuilder;

import io.swagger.v3.oas.annotations.enums.ParameterIn;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springdoc.webflux.core.fn.SpringdocRouteBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import run.ikaros.api.constant.OpenApiConst;
import run.ikaros.api.core.role.Role;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.server.endpoint.CoreEndpoint;
import run.ikaros.server.security.authorization.MasterAuthorityChecker;

/**
 * 角色管理接口，角色的创建、修改与删除仅允许 MASTER 调用.
 */
@Slf4j
@Component
public class RoleEndpoint implements CoreEndpoint {
    private final RoleService roleService;

    public RoleEndpoint(RoleService roleService) {
        this.roleService = roleService;
    }

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        var tag = OpenApiConst.CORE_VERSION + "/role";
        return SpringdocRouteBuilder.route()
            .GET("/roles", this::getRoles,
                builder -> builder.operationId("GetRoles")
                    .tag(tag).description("Get Roles")
                    .response(responseBuilder()
                        .implementationArray(Role.class)))

            .POST("/role", this::postRole,
                builder -> builder.operationId("CreateRole")
                    .tag(tag).description("Create Role, only MASTER can.")
                    .requestBody(requestBodyBuilder()
                        .implementation(Role.class)
                        .required(true)
                        .description("Role"))
                    .response(responseBuilder()
                        .implementationArray(Role.class)))

            .PUT("/role", this::putRole,
                builder -> builder.operationId("UpdateRole")
                    .tag(tag).description("Update Role, only MASTER can.")
                    .requestBody(requestBodyBuilder()
                        .implementation(Role.class)
                        .required(true)
                        .description("Role"))
                    .response(responseBuilder()
                        .implementationArray(Role.class)))

            .DELETE("/role/id/{id}", this::deleteRoleById,
                builder -> builder.operationId("DeleteRoleById")
                    .tag(tag).description("Delete Role By Id, only MASTER can.")
                    .parameter(parameterBuilder()
                        .in(ParameterIn.PATH)
                        .required(true)
                        .name("id")
                        .description("Role id")))

            .build();
    }

    private Mono<ServerResponse> getRoles(ServerRequest serverRequest) {
        return roleService.findAll()
            .collectList()
            .flatMap(roles -> ServerResponse.ok().bodyValue(roles));
    }

    Mono<ServerResponse> postRole(ServerRequest serverRequest) {
        return MasterAuthorityChecker.currentAuthentication()
            .flatMap(authentication -> {
                if (!MasterAuthorityChecker.isMaster(authentication)) {
                    return forbidden();
                }
                return serverRequest.bodyToMono(Role.class)
                    .flatMap(roleService::save)
                    .flatMap(role -> ServerResponse.ok().bodyValue(role));
            });
    }

    Mono<ServerResponse> putRole(ServerRequest serverRequest) {
        return MasterAuthorityChecker.currentAuthentication()
            .flatMap(authentication -> {
                if (!MasterAuthorityChecker.isMaster(authentication)) {
                    return forbidden();
                }
                return serverRequest.bodyToMono(Role.class)
                    .flatMap(roleService::save)
                    .flatMap(role -> ServerResponse.ok().bodyValue(role));
            });
    }

    Mono<ServerResponse> deleteRoleById(ServerRequest serverRequest) {
        return MasterAuthorityChecker.currentAuthentication()
            .flatMap(authentication -> {
                if (!MasterAuthorityChecker.isMaster(authentication)) {
                    return forbidden();
                }
                final UUID roleId = UuidV7Utils.fromString(serverRequest.pathVariable("id"));
                return roleService.deleteById(roleId)
                    .then(ServerResponse.ok().build());
            });
    }

    private static Mono<ServerResponse> forbidden() {
        return ServerResponse.status(HttpStatus.FORBIDDEN).build();
    }
}
