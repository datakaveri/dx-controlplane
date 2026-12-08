package org.cdpg.dx.aaa.organization.factory;

import io.vertx.ext.web.client.WebClient;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.email.util.EmailComposer;
import org.cdpg.dx.aaa.item.service.ItemService;
import org.cdpg.dx.aaa.item.service.ItemServiceImpl;
import org.cdpg.dx.aaa.organization.controller.OrganizationController;
import org.cdpg.dx.aaa.organization.dao.OrganizationDAO;
import org.cdpg.dx.aaa.organization.dao.impl.OrganizationDAOImpl;
import org.cdpg.dx.aaa.organization.service.DeptAdminScopeResolver;
import org.cdpg.dx.aaa.organization.service.OrganizationHierarchyService;
import org.cdpg.dx.aaa.organization.service.impl.OrganizationHierarchyServiceImpl;
import org.cdpg.dx.aaa.provider.controller.ProviderController;
import org.cdpg.dx.aaa.provider.handler.ProviderRoleHandler;
import org.cdpg.dx.aaa.organization.dao.OrganizationDAOFactory;
import org.cdpg.dx.aaa.organization.handler.*;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.organization.service.OrganizationServiceImpl;
import org.cdpg.dx.aaa.user.service.UserService;
import org.cdpg.dx.acl.policy.dao.PolicyDao;
import org.cdpg.dx.acl.policy.dao.impl.PolicyDaoImpl;
import org.cdpg.dx.auditing.handler.AuditingHandler;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.database.elastic.service.ElasticsearchService;
import org.cdpg.dx.database.postgres.service.PostgresService;
import org.cdpg.dx.keycloak.service.KeycloakUserService;

public class OrganizationControllerFactory {

  private static final Logger LOGGER = LogManager.getLogger(OrganizationControllerFactory.class);

  private OrganizationControllerFactory() {}

  /* =========================
   * todo: UserService to be removed later this is a temporary measure
   *  because currently user service requires organization service and virce versa so, need to break the cyclic dependency
   *  possibly with the help of orchestrator
   * ========================= */
  public static OrganizationController create(
      UserService userService,
      AuditingHandler auditingHandler,
      EmailComposer emailComposer,
      PostgresService pgService,
      ElasticsearchService esService,
      KeycloakUserService keycloakUserService,
      URNGenerator urnGenerator,
      WebClient webClient,
      Boolean kycRequired,
      String docIndex,
      String deletedDocsIdex,
      String apdURL) {

    OrganizationDAOFactory organizationDAOFactory = new OrganizationDAOFactory(pgService);

    PolicyDao policyDao = new PolicyDaoImpl(pgService);

    ItemService itemService =
        new ItemServiceImpl(
            esService, keycloakUserService, pgService, policyDao, webClient, docIndex,
            deletedDocsIdex, apdURL);

    OrganizationDAO organizationDAO = new OrganizationDAOImpl(pgService);
    OrganizationHierarchyService organizationHierarchyService =
        new OrganizationHierarchyServiceImpl(
            organizationDAO, organizationDAOFactory.organizationHierarchyNodeDAO());

    OrganizationService organizationService =
        new OrganizationServiceImpl(organizationDAOFactory, keycloakUserService, itemService, organizationHierarchyService);

    /* =========================
     * Handlers (share service)
     * ========================= */

    OrganizationCommandHandler commandHandler =
        new OrganizationCommandHandler(organizationService, urnGenerator);

    OrganizationQueryHandler queryHandler =
        new OrganizationQueryHandler(organizationService, urnGenerator);

    OrganizationCreateRequestHandler createRequestHandler =
        new OrganizationCreateRequestHandler(
            organizationService, keycloakUserService, emailComposer, urnGenerator);



    OrganizationHierarchyHandler organizationHierarchyHandler =
        new OrganizationHierarchyHandler(organizationService, urnGenerator);

    OrganizationHierarchyDefinitionHandler organizationHierarchyDefinitionHandler =
        new OrganizationHierarchyDefinitionHandler(
            organizationService, urnGenerator, emailComposer);

    DeptAdminAccessHandler deptAdminAccess =
        new DeptAdminAccessHandler(
            new DeptAdminScopeResolver(
                organizationDAOFactory.organizationUserDAO(),
                organizationDAOFactory.organizationUserDepartmentDAO(),
                organizationHierarchyService),
            organizationHierarchyService);

    DeptAdminHandler deptAdminHandler =
        new DeptAdminHandler(organizationService, userService, urnGenerator, deptAdminAccess);

    OrganizationUserHandler userHandler =
        new OrganizationUserHandler(
            organizationService, userService, urnGenerator, deptAdminAccess);

    OrganizationJoinRequestHandler joinRequestHandler =
        new OrganizationJoinRequestHandler(
            organizationService,
            userService,
            keycloakUserService,
            emailComposer,
            urnGenerator,
            deptAdminAccess);

    /* =========================
     * Controller (ONLY wiring)
     * ========================= */

    return new OrganizationController(
        commandHandler,
        queryHandler,
        createRequestHandler,
        joinRequestHandler,
        organizationHierarchyHandler,
        organizationHierarchyDefinitionHandler,
        deptAdminHandler,
        userHandler,
        deptAdminAccess,
        auditingHandler,
        kycRequired);
  }

  public static ProviderController createProviderController(
      OrganizationService organizationService,
      UserService userService,
      EmailComposer emailComposer,
      URNGenerator urnGenerator,
      AuditingHandler auditingHandler,
      PostgresService pgService,
      Boolean kycRequired) {

    DeptAdminAccessHandler deptAdminAccess = DeptAdminAccessHandler.create(pgService);
    ProviderRoleHandler providerRoleHandler =
        new ProviderRoleHandler(
            organizationService, userService, emailComposer, urnGenerator, deptAdminAccess);

    return new ProviderController(
        providerRoleHandler,
        deptAdminAccess,
        auditingHandler,
        kycRequired);
  }

  /* =========================
  todo: this method is to be removed later this is just to help with the migration
   * ========================= */
  public static OrganizationService createService(
      PostgresService pgService, KeycloakUserService keycloakUserService, ItemService itemService,
      OrganizationHierarchyService organizationHierarchyService) {
    OrganizationDAOFactory organizationDAOFactory = new OrganizationDAOFactory(pgService);
    return new OrganizationServiceImpl(organizationDAOFactory, keycloakUserService, itemService,
        organizationHierarchyService);
  }
}