package org.cdpg.dx.aaa.shareAssets.factory;

import org.cdpg.dx.aaa.organization.handler.DeptAdminAccessHandler;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.shareAssets.controller.VisibilityController;
import org.cdpg.dx.aaa.shareAssets.dao.VisibilityDao;
import org.cdpg.dx.aaa.shareAssets.dao.impl.VisibilityDaoImpl;
import org.cdpg.dx.aaa.shareAssets.service.VisibilityService;
import org.cdpg.dx.aaa.shareAssets.service.impl.VisibilityServiceImpl;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.database.elastic.service.ElasticsearchService;
import org.cdpg.dx.database.postgres.service.PostgresService;
import org.cdpg.dx.keycloak.service.KeycloakUserService;

public class VisibilityControllerFactory {

  public static VisibilityController createController(
      PostgresService postgresService,
      ElasticsearchService elasticsearchService,
      KeycloakUserService keycloakUserService,
      OrganizationService organizationService,
      String docIndex,
      URNGenerator unrGenerator) {
    VisibilityDao visibilityDao = new VisibilityDaoImpl(postgresService);
    VisibilityService visibilityService =
        new VisibilityServiceImpl(
            visibilityDao, keycloakUserService, organizationService, elasticsearchService, docIndex);
    return new VisibilityController(
        visibilityService,
        elasticsearchService,
        keycloakUserService,
        DeptAdminAccessHandler.create(postgresService),
        docIndex,
        unrGenerator);
  }
}
