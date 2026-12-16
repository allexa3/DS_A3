package ro.tuc.ds.lb.consumer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Only the routing key of the reading is needed here; the body is forwarded untouched. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MeasurementMessage(@JsonProperty("device_id") String deviceId) {
}
