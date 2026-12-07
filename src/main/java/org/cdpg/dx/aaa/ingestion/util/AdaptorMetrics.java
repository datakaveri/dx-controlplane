package org.cdpg.dx.aaa.ingestion.util;

/**
 * Naming for adaptor metrics routing.
 *
 * <p>Each vhost has its own {@code adaptor-metrics} queue, because RabbitMQ cannot bind across
 * vhosts:
 *
 * <ul>
 *   <li>NGSI-LD (prod vhost): metrics are published on the dataset's own exchange {@code <id>}
 *       with routing key {@code <id>/metrics}.
 *   <li>GATEWAY (internal vhost): metrics are published on a dedicated exchange {@code <id>}
 *       with routing key {@code <id>/metrics}. It shares its name with the connector's RPC queue
 *       {@code <id>}; RabbitMQ keeps exchange and queue names in separate namespaces.
 * </ul>
 *
 * <p>This keeps every adaptor on the single vhost it already uses.
 */
public final class AdaptorMetrics {

  public static final String CONFIG_KEY = "adaptorMetricsQueue";
  public static final String DEFAULT_QUEUE = "adaptor-metrics";

  private static final String ROUTING_KEY_SUFFIX = "/metrics";

  private AdaptorMetrics() {}

  public static String routingKey(String datasetId) {
    return datasetId + ROUTING_KEY_SUFFIX;
  }

  /** Kept as a single hook so a prefix/suffix can be introduced later in one place. */
  public static String gatewayExchange(String datasetId) {
    return datasetId;
  }
}
