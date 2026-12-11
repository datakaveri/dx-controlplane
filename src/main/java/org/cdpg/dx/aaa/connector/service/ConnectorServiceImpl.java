package org.cdpg.dx.aaa.connector.service;

import io.vertx.core.Future;
import io.vertx.core.Promise;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.ingestion.util.AdaptorMetrics;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.databroker.model.RegisterQueueModel;
import org.cdpg.dx.databroker.service.DataBrokerService;
import org.cdpg.dx.databroker.util.PermissionOpType;
import org.cdpg.dx.databroker.util.Vhosts;

public class ConnectorServiceImpl implements ConnectorService {
  private static final Logger LOGGER = LogManager.getLogger(ConnectorServiceImpl.class);
  private final DataBrokerService dataBrokerService;
  private final String publishEx;
  private final String adaptorMetricsInternalQueue;

  public ConnectorServiceImpl(
      DataBrokerService dataBrokerService, String publishEx, String adaptorMetricsInternalQueue) {
    this.dataBrokerService = dataBrokerService;
    this.publishEx = publishEx;
    this.adaptorMetricsInternalQueue = adaptorMetricsInternalQueue;
  }

  @Override
  public Future<RegisterQueueModel> createConnector(String userId, String assetId) {
    Promise<RegisterQueueModel> promise = Promise.promise();
    if (assetId == null || assetId.isEmpty() || userId == null || userId.isEmpty()) {
      promise.fail(new DxBadRequestException("Invalid input or blank value"));
      return promise.future();
    }

    dataBrokerService
        .registerQueue(userId, assetId, Vhosts.IUDX_INTERNAL)
        .compose(
            queueCreated -> {
              LOGGER.info("Queue created in DataBroker {}", queueCreated.toJson());
              return dataBrokerService
                  .queueBinding(publishEx, assetId, assetId, Vhosts.IUDX_INTERNAL)
                  .map(v -> queueCreated);
            })
        .compose(
            queueBinded -> {
              LOGGER.info("Queue Binding successful");
              return dataBrokerService
                  .updatePermission(
                      userId, assetId, PermissionOpType.ADD_READ, Vhosts.IUDX_INTERNAL)
                  .map(v -> queueBinded);
            })
        .compose(
            queueBinded -> {
              LOGGER.info("Updated read permission for user");
              return dataBrokerService
                  .updatePermission(
                      userId, "amq.default", PermissionOpType.ADD_WRITE, Vhosts.IUDX_INTERNAL)
                  .map(v -> queueBinded);
            })
        .compose(queueModel -> createMetricsExchange(userId, assetId).map(v -> queueModel))
        .onSuccess(
            permissionUpdated -> {
              LOGGER.info("Permission updated successfully");
              promise.complete(permissionUpdated);
            })
        .onFailure(
            err -> {
              LOGGER.error("Error in creating connector: {}", err.getMessage());
              promise.fail(err);
            });
    return promise.future();
  }

  @Override
  public Future<Void> deleteConnector(String userId, String assetId) {
    Promise<Void> promise = Promise.promise();
    if (assetId == null || assetId.isEmpty() || userId == null || userId.isEmpty()) {
      promise.fail(new DxBadRequestException("Invalid input or blank value"));
      return promise.future();
    }

    dataBrokerService
        .deleteQueue(assetId, Vhosts.IUDX_INTERNAL)
        .compose(
            queueDeleted -> {
              LOGGER.info("Queue deleted in DataBroker");
              return dataBrokerService.updatePermission(
                  userId, assetId, PermissionOpType.DELETE_READ, Vhosts.IUDX_INTERNAL);
            })
        .compose(v -> deleteMetricsExchange(userId, assetId))
        .onSuccess(
            permissionUpdated -> {
              LOGGER.debug("Permission updated successfully");
              LOGGER.debug("Connector deleted successfully");
              promise.complete();
            })
        .onFailure(
            err -> {
              LOGGER.error("Error in deleting connector: {}", err.getMessage());
              promise.fail(err);
            });
    return promise.future();
  }

  /**
   * Creates the gateway metrics exchange in the internal vhost (the same vhost the gateway adaptor
   * already connects to), binds it to the internal-vhost adaptor metrics queue and lets the user
   * publish on it.
   */
  private Future<Void> createMetricsExchange(String userId, String assetId) {
    String metricsExchange = AdaptorMetrics.gatewayExchange(assetId);
    return dataBrokerService
        .registerExchange(userId, metricsExchange, Vhosts.IUDX_INTERNAL)
        .compose(
            exchange -> {
              LOGGER.info("Metrics exchange {} created", metricsExchange);
              return dataBrokerService.queueBinding(
                  metricsExchange,
                  adaptorMetricsInternalQueue,
                  AdaptorMetrics.routingKey(assetId),
                  Vhosts.IUDX_INTERNAL);
            })
        .compose(
            bound -> {
              LOGGER.info("Metrics exchange bound to {}", adaptorMetricsInternalQueue);
              return dataBrokerService.updatePermission(
                  userId, metricsExchange, PermissionOpType.ADD_WRITE, Vhosts.IUDX_INTERNAL);
            });
  }

  /**
   * Deleting the exchange also removes its binding to the internal-vhost adaptor metrics queue.
   */
  private Future<Void> deleteMetricsExchange(String userId, String assetId) {
    String metricsExchange = AdaptorMetrics.gatewayExchange(assetId);
    return dataBrokerService
        .deleteExchange(metricsExchange, userId, Vhosts.IUDX_INTERNAL)
        .compose(
            deleted ->
                dataBrokerService.updatePermission(
                    userId, metricsExchange, PermissionOpType.DELETE_WRITE, Vhosts.IUDX_INTERNAL));
  }
}
