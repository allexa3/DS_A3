package ro.tuc.ds.ws.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Monitoring service -> WebSocket service (routing key notification.overconsumption). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OverconsumptionEvent(String type, String deviceId, String deviceName, String userId, String hourStart,
                                   double totalKwh, double maxConsumption, String timestamp) {
}
