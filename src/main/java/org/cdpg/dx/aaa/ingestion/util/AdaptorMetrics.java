package org.cdpg.dx.aaa.ingestion.util;

/**
 * Naming for adaptor metrics routing.
 *
 * <p>Each vhost has its own metrics queue, because RabbitMQ cannot bind across vhosts. The queues
 * are named after the vhost they live in, so the two are never confused:
 *
 * <ul>
 *   <li>NGSI-LD (prod vhost, queue {@code adaptor-metrics-prod}): metrics are published on the
 *       dataset's own exchange {@code <id>} with routing key {@code <id>/metrics}.
 *   <li>GATEWAY (internal vhost, queue {@code adaptor-metrics-internal}): metrics are published on
 *       a dedicated exchange {@code <id>} with routing key {@code <id>/metrics}. It shares its name
 *       with the connector's RPC queue {@code <id>}; RabbitMQ keeps exchange and queue names in
 *       separate namespaces.
 * </ul>
 *
 * <p>This keeps every adaptor on the single vhost it already uses.
 */
public final class AdaptorMetrics {

  public static final String PROD_QUEUE_CONFIG_KEY = "adaptorMetricsProdQueue";
  public static final String DEFAULT_PROD_QUEUE = "adaptor-metrics-prod";

  public static final String INTERNAL_QUEUE_CONFIG_KEY = "adaptorMetricsInternalQueue";
  public static final String DEFAULT_INTERNAL_QUEUE = "adaptor-metrics-internal";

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
