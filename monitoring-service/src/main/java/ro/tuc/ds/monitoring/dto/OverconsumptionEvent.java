package ro.tuc.ds.monitoring.dto;

/**
 * Notification published on the Synchronization Broker (routing key {@code notification.overconsumption}) when the
 * energy consumed by a device during one hour exceeds its maximum. Consumed by the WebSocket service.
 */
public record OverconsumptionEvent(String type, String deviceId, String deviceName, String userId, String hourStart,
                                   double totalKwh, double maxConsumption, String timestamp) {
}
