/*
 * Copyright 2026 Anton Tananaev (anton@traccar.org)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.handler.codec.mqtt.MqttConnectMessage;
import io.netty.handler.codec.mqtt.MqttPublishMessage;
import jakarta.json.Json;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.BaseMqttProtocolDecoder;
import org.traccar.Protocol;
import org.traccar.config.Keys;
import org.traccar.helper.UnitsConverter;
import org.traccar.model.Position;
import org.traccar.protocol.fitrider.FitriderAckSet;
import org.traccar.protocol.fitrider.FitriderPendingCommands;
import org.traccar.session.DeviceSession;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public class FitriderProtocolDecoder extends BaseMqttProtocolDecoder {

    private static final Logger LOGGER = LoggerFactory.getLogger(FitriderProtocolDecoder.class);

    private static final int MAX_LOGGED_PAYLOAD = 512;
    private static final long MIN_EPOCH_SECONDS = 1_000_000_000L;
    private static final long MIN_EPOCH_MILLIS = 1_000_000_000_000L;

    private static final class TelemetryState {
        private Integer batteryLevel;
        private Double battery;
        private Boolean ignition;
        private String status;
        private Integer posture;
        private Integer vibrationSensitivity;
        private Boolean stationAttached;
        private Integer speedLimit;
        private Long hours;
        private Double odometer;
        private Integer tripDuration;
        private Double odometerTrip;
        private Integer errorCode;
    }

    private final ConcurrentHashMap<Long, TelemetryState> telemetryByDevice = new ConcurrentHashMap<>();
    private final FitriderPendingCommands pendingCommands = new FitriderPendingCommands();

    public FitriderProtocolDecoder(Protocol protocol) {
        super(protocol);
    }

    public void setPendingCommand(long deviceId, String type) {
        pendingCommands.set(deviceId, type);
    }

    private TelemetryState telemetryState(long deviceId) {
        return telemetryByDevice.computeIfAbsent(deviceId, id -> new TelemetryState());
    }

    private void injectCachedTelemetry(Position position, long deviceId) {
        TelemetryState state = telemetryByDevice.get(deviceId);
        if (state == null) {
            state = seedFromLastPosition(deviceId);
            if (state == null) {
                return;
            }
        }
        if (!position.hasAttribute(Position.KEY_BATTERY_LEVEL) && state.batteryLevel != null) {
            position.set(Position.KEY_BATTERY_LEVEL, state.batteryLevel);
        }
        if (!position.hasAttribute(Position.KEY_BATTERY) && state.battery != null) {
            position.set(Position.KEY_BATTERY, state.battery);
        }
        if (!position.hasAttribute(Position.KEY_IGNITION) && state.ignition != null) {
            position.set(Position.KEY_IGNITION, state.ignition);
        }
        if (!position.hasAttribute(Position.KEY_STATUS) && state.status != null) {
            position.set(Position.KEY_STATUS, state.status);
        }
        if (!position.hasAttribute("posture") && state.posture != null) {
            position.set("posture", state.posture);
        }
        if (!position.hasAttribute("vibrationSensitivity") && state.vibrationSensitivity != null) {
            position.set("vibrationSensitivity", state.vibrationSensitivity);
        }
        if (!position.hasAttribute("stationAttached") && state.stationAttached != null) {
            position.set("stationAttached", state.stationAttached);
        }
        if (!position.hasAttribute(Position.KEY_SPEED_LIMIT) && state.speedLimit != null) {
            position.set(Position.KEY_SPEED_LIMIT, state.speedLimit);
        }
        if (!position.hasAttribute(Position.KEY_HOURS) && state.hours != null) {
            position.set(Position.KEY_HOURS, state.hours);
        }
        if (!position.hasAttribute(Position.KEY_ODOMETER) && state.odometer != null) {
            position.set(Position.KEY_ODOMETER, state.odometer);
        }
        if (!position.hasAttribute("tripDuration") && state.tripDuration != null) {
            position.set("tripDuration", state.tripDuration);
        }
        if (!position.hasAttribute(Position.KEY_ODOMETER_TRIP) && state.odometerTrip != null) {
            position.set(Position.KEY_ODOMETER_TRIP, state.odometerTrip);
        }
        if (!position.hasAttribute("errorCode") && state.errorCode != null) {
            position.set("errorCode", state.errorCode);
        }
    }

    private TelemetryState seedFromLastPosition(long deviceId) {
        if (getCacheManager() == null) {
            return null;
        }
        Position last = getCacheManager().getPosition(deviceId);
        if (last == null) {
            return null;
        }
        TelemetryState seeded = new TelemetryState();
        if (last.getAttributes().get(Position.KEY_BATTERY_LEVEL) instanceof Number n) {
            seeded.batteryLevel = n.intValue();
        }
        if (last.getAttributes().get(Position.KEY_BATTERY) instanceof Number n) {
            seeded.battery = n.doubleValue();
        }
        if (last.getAttributes().get(Position.KEY_IGNITION) instanceof Boolean b) {
            seeded.ignition = b;
        }
        if (last.getAttributes().get(Position.KEY_STATUS) instanceof String s) {
            seeded.status = s;
        }
        if (last.getAttributes().get("posture") instanceof Number n) {
            seeded.posture = n.intValue();
        }
        if (last.getAttributes().get("vibrationSensitivity") instanceof Number n) {
            seeded.vibrationSensitivity = n.intValue();
        }
        if (last.getAttributes().get("stationAttached") instanceof Boolean b) {
            seeded.stationAttached = b;
        }
        if (last.getAttributes().get(Position.KEY_SPEED_LIMIT) instanceof Number n) {
            seeded.speedLimit = n.intValue();
        }
        if (last.getAttributes().get(Position.KEY_HOURS) instanceof Number n) {
            seeded.hours = n.longValue();
        }
        if (last.getAttributes().get(Position.KEY_ODOMETER) instanceof Number n) {
            seeded.odometer = n.doubleValue();
        }
        if (last.getAttributes().get("tripDuration") instanceof Number n) {
            seeded.tripDuration = n.intValue();
        }
        if (last.getAttributes().get(Position.KEY_ODOMETER_TRIP) instanceof Number n) {
            seeded.odometerTrip = n.doubleValue();
        }
        if (last.getAttributes().get("errorCode") instanceof Number n) {
            seeded.errorCode = n.intValue();
        }
        return telemetryByDevice.computeIfAbsent(deviceId, id -> seeded);
    }

    @Override
    protected boolean authenticate(MqttConnectMessage message) {
        String username = getConfig().getString(Keys.PROTOCOL_USERNAME.withPrefix(getProtocolName()));
        String password = getConfig().getString(Keys.PROTOCOL_PASSWORD.withPrefix(getProtocolName()));
        if (username == null && password == null) {
            return true;
        }
        String clientUsername = message.payload().userName();
        byte[] passwordBytes = message.payload().passwordInBytes();
        String clientPassword = passwordBytes != null ? new String(passwordBytes, StandardCharsets.UTF_8) : null;
        return Objects.equals(username, clientUsername) && Objects.equals(password, clientPassword);
    }

    private static JsonValue getValue(JsonObject json, String key) {
        JsonValue value = json.get(key);
        if (value == null) {
            for (String candidate : json.keySet()) {
                if (candidate.trim().equals(key)) {
                    value = json.get(candidate);
                    break;
                }
            }
        }
        return value;
    }

    private static String getString(JsonObject json, String key) {
        JsonValue value = getValue(json, key);
        if (value instanceof JsonString string) {
            return string.getString();
        } else if (value != null && value.getValueType() != JsonValue.ValueType.NULL) {
            return value.toString();
        }
        return null;
    }

    private static Double getDouble(JsonObject json, String key) {
        JsonValue value = getValue(json, key);
        try {
            if (value instanceof JsonNumber number) {
                return number.doubleValue();
            } else if (value instanceof JsonString string) {
                return Double.parseDouble(string.getString());
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }

    private static Integer getInteger(JsonObject json, String key) {
        Double value = getDouble(json, key);
        return value != null ? value.intValue() : null;
    }

    private static Date getTime(JsonObject json) {
        Double timestamp = getDouble(json, "t");
        if (timestamp != null) {
            if (timestamp >= MIN_EPOCH_MILLIS) {
                return new Date(timestamp.longValue());
            } else if (timestamp >= MIN_EPOCH_SECONDS) {
                return new Date((long) (timestamp * 1000));
            }
        }
        return new Date();
    }

    private Position newPosition(DeviceSession deviceSession, Date time) {
        Position position = new Position(getProtocolName());
        position.setDeviceId(deviceSession.getDeviceId());
        position.setTime(time);
        return position;
    }

    private void anchorLastLocation(Position position) {
        Position last = getCacheManager() != null ? getCacheManager().getPosition(position.getDeviceId()) : null;
        if (last != null && last.getValid()) {
            position.setValid(true);
            position.setLatitude(last.getLatitude());
            position.setLongitude(last.getLongitude());
            position.setAltitude(last.getAltitude());
            position.setCourse(last.getCourse());
            position.setOutdated(false);
        } else {
            getLastLocation(position, position.getDeviceTime());
        }
    }

    private Object decodeLocation(DeviceSession deviceSession, JsonObject json) {
        String location = getString(json, "g");
        if (location == null) {
            return null;
        }
        String[] values = location.split(",");
        if (values.length < 2) {
            return null;
        }

        double latitude;
        double longitude;
        try {
            latitude = Double.parseDouble(values[0].trim());
            longitude = Double.parseDouble(values[1].trim());
        } catch (NumberFormatException e) {
            return null;
        }
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) {
            return null;
        }

        Position position = newPosition(deviceSession, getTime(json));
        position.setValid(true);
        position.setLatitude(latitude);
        position.setLongitude(longitude);

        Double timestamp = getDouble(json, "t");
        if (timestamp != null && timestamp < MIN_EPOCH_SECONDS) {
            position.set(Position.KEY_INDEX, timestamp.intValue());
        }

        if (values.length > 2) {
            position.set("businessType", values[2].trim());
            if ("1".equals(values[2].trim())) {
                position.addAlarm(Position.ALARM_GENERAL);
            }
        }
        if (values.length > 3) {
            position.set("locationType", values[3].trim());
            position.set(Position.KEY_APPROXIMATE, "1".equals(values[3].trim()));
        }
        injectCachedTelemetry(position, deviceSession.getDeviceId());
        return position;
    }

    private Object decodeStatus(DeviceSession deviceSession, JsonObject json) {
        Position position = newPosition(deviceSession, new Date());
        anchorLastLocation(position);
        TelemetryState state = telemetryState(deviceSession.getDeviceId());

        Integer battery = getInteger(json, "b");
        if (battery != null) {
            position.set(Position.KEY_BATTERY_LEVEL, battery);
            state.batteryLevel = battery;
        }
        Integer powerStatus = getInteger(json, "c");
        if (powerStatus != null) {
            boolean ignition = powerStatus == 0;
            String statusText = ignition ? "on" : "off";
            position.set(Position.KEY_IGNITION, ignition);
            position.set(Position.KEY_STATUS, statusText);
            state.ignition = ignition;
            state.status = statusText;
        }
        Integer posture = getInteger(json, "s");
        if (posture != null) {
            position.set("posture", posture);
            state.posture = posture;
            if (posture == 1) {
                position.addAlarm(Position.ALARM_FALL_DOWN);
            }
        }
        Double voltage = getDouble(json, "r");
        if (voltage != null) {
            position.set(Position.KEY_BATTERY, voltage);
            state.battery = voltage;
        }
        Integer sensitivity = getInteger(json, "v");
        if (sensitivity != null) {
            position.set("vibrationSensitivity", sensitivity);
            state.vibrationSensitivity = sensitivity;
        }
        Integer station = getInteger(json, "x");
        if (station != null) {
            boolean attached = station == 1;
            position.set("stationAttached", attached);
            state.stationAttached = attached;
        }
        injectCachedTelemetry(position, deviceSession.getDeviceId());
        return position;
    }

    private Object decodeParameters(DeviceSession deviceSession, JsonObject json) {
        Position position = newPosition(deviceSession, new Date());
        anchorLastLocation(position);
        TelemetryState state = telemetryState(deviceSession.getDeviceId());

        Integer speedLimit = getInteger(json, "k");
        if (speedLimit != null) {
            int limit = speedLimit - 2000;
            position.set(Position.KEY_SPEED_LIMIT, limit);
            state.speedLimit = limit;
        }
        Double speed = getDouble(json, "p");
        if (speed != null) {
            position.setSpeed(UnitsConverter.knotsFromKph(speed));
        }
        Integer error = getInteger(json, "e");
        if (error != null) {
            position.set("errorCode", error);
            state.errorCode = error;
            if (error != 0) {
                position.addAlarm(Position.ALARM_FAULT);
            }
        }
        Integer battery = getInteger(json, "b");
        if (battery != null) {
            position.set(Position.KEY_BATTERY_LEVEL, battery);
            state.batteryLevel = battery;
        }
        Integer totalTime = getInteger(json, "y");
        if (totalTime != null) {
            long hours = totalTime * 1000L;
            position.set(Position.KEY_HOURS, hours);
            state.hours = hours;
        }
        Double totalMileage = getDouble(json, "q");
        if (totalMileage != null) {
            double odometer = totalMileage * 1000;
            position.set(Position.KEY_ODOMETER, odometer);
            state.odometer = odometer;
        }
        Integer tripTime = getInteger(json, "w");
        if (tripTime != null) {
            position.set("tripDuration", tripTime);
            state.tripDuration = tripTime;
        }
        Double tripMileage = getDouble(json, "z");
        if (tripMileage != null) {
            double odometerTrip = tripMileage * 1000;
            position.set(Position.KEY_ODOMETER_TRIP, odometerTrip);
            state.odometerTrip = odometerTrip;
        }
        Integer powerStatus = getInteger(json, "c");
        if (powerStatus != null) {
            boolean ignition = powerStatus == 0;
            String statusText = ignition ? "on" : "off";
            position.set(Position.KEY_IGNITION, ignition);
            position.set(Position.KEY_STATUS, statusText);
            state.ignition = ignition;
            state.status = statusText;
        }
        injectCachedTelemetry(position, deviceSession.getDeviceId());
        return position;
    }

    private Object decodeVibration(DeviceSession deviceSession, JsonObject json) {
        Position position = newPosition(deviceSession, new Date());
        anchorLastLocation(position);

        Integer vibration = getInteger(json, "s");
        if (vibration != null) {
            position.set("vibration", vibration);
            if (vibration == 1) {
                position.addAlarm(Position.ALARM_VIBRATION);
            }
        }
        injectCachedTelemetry(position, deviceSession.getDeviceId());
        return position;
    }

    private Object decodeVersion(DeviceSession deviceSession, JsonObject json) {
        // Firmware/hardware version reply: informational only. Its "s" field
        // is vehicle power state, not a status code, so it never goes
        // through the acknowledgement path (no KEY_RESULT/ackAction).
        Position position = newPosition(deviceSession, new Date());
        anchorLastLocation(position);
        position.set(Position.KEY_VERSION_HW, getString(json, "h"));
        position.set(Position.KEY_VERSION_FW, getString(json, "f"));
        position.set("simNumber", getString(json, "c"));
        position.set("imei", getString(json, "m"));
        injectCachedTelemetry(position, deviceSession.getDeviceId());
        return position;
    }

    private Object decodeAcknowledgement(DeviceSession deviceSession, JsonObject json, int action) {
        Position position = newPosition(deviceSession, new Date());
        anchorLastLocation(position);

        Integer status = getInteger(json, "s");
        String pending = pendingCommands.resolve(deviceSession.getDeviceId(), action);
        // Standard result convention shared with other protocols: bare
        // status in KEY_RESULT ("0" = success, anything else = failure),
        // which CommandResultEventHandler copies onto the commandResult
        // event. The numeric ack action rides along as ackAction so
        // consumers can correlate the ack to the command that was sent
        // (Fitcoo ack code = sent action + 1).
        if (status != null) {
            position.set(Position.KEY_RESULT, String.valueOf(status));
            position.set("ackAction", action);
        }
        FitriderAckSet.apply(position, action, status, pending);

        switch (action) {
            case 25 -> position.set("imei", getString(json, "h"));
            case 98 -> {
                Integer signal = getInteger(json, "x");
                if (signal != null) {
                    position.set(Position.KEY_RSSI, signal);
                }
            }
            default -> {
            }
        }
        injectCachedTelemetry(position, deviceSession.getDeviceId());
        return position;
    }

    @Override
    protected Object decode(DeviceSession deviceSession, MqttPublishMessage message) throws Exception {
        JsonObject json;
        ByteBuf payload = message.payload();
        byte[] bytes = new byte[payload.readableBytes()];
        payload.getBytes(payload.readerIndex(), bytes);
        try {
            json = Json.createReader(new ByteArrayInputStream(bytes)).readObject();
        } catch (RuntimeException e) {
            // Some firmware builds emit JSON with typographic quotation marks
            String normalized = new String(bytes, StandardCharsets.UTF_8)
                    .replace('\u201C', '"')
                    .replace('\u201D', '"')
                    .replace('\uFF02', '"');
            try {
                json = Json.createReader(new StringReader(normalized)).readObject();
            } catch (RuntimeException ignored) {
                int length = Math.min(bytes.length, MAX_LOGGED_PAYLOAD);
                LOGGER.warn("Unsupported payload on topic {} ({} bytes): {}",
                        message.variableHeader().topicName(), bytes.length,
                        ByteBufUtil.hexDump(payload, payload.readerIndex(), length));
                return null;
            }
        }

        Integer action = getInteger(json, "a");
        LOGGER.info("Fitrider payload: {}", json);
        if (action == null) {
            return null;
        }
        return switch (action) {
            case 19 -> decodeLocation(deviceSession, json);
            case 27 -> decodeStatus(deviceSession, json);
            case 57 -> decodeVibration(deviceSession, json);
            case 16 -> decodeParameters(deviceSession, json);
            case 17 -> {
                Position position = newPosition(deviceSession, new Date());
                anchorLastLocation(position);
                Integer error = getInteger(json, "e");
                if (error != null) {
                    position.set("errorCode", error);
                }
                position.addAlarm(Position.ALARM_FAULT);
                injectCachedTelemetry(position, deviceSession.getDeviceId());
                yield position;
            }
            case 22 -> decodeVersion(deviceSession, json);
            case 2, 4, 6, 8, 10, 12, 14, 25, 34, 36, 38, 40, 42, 44, 50, 54, 61, 63, 66, 68, 69, 72, 74, 76,
                    78, 80, 84, 98, 102, 104, 106, 108, 110 -> decodeAcknowledgement(deviceSession, json, action);
            default -> null;
        };
    }

}
