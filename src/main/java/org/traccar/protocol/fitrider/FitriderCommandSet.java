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
package org.traccar.protocol.fitrider;

import io.netty.handler.codec.mqtt.MqttQoS;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import org.traccar.model.Command;

import java.util.List;

/**
 * Single source of truth for the commands the Fitrider (Fitcoo MQTT) hardware supports.
 *
 * <p>To add a new command, add its action and payload here and list the Traccar command type in
 * {@link #supportedDataCommands()}. The encoder and the protocol registration both read from this
 * class, so no other file needs to change.
 */
public final class FitriderCommandSet {

    public static final int ACTION_POWER_ON = 1;
    public static final int ACTION_POWER_OFF = 3;
    public static final int ACTION_SET_SPEED_LIMIT = 13;
    public static final int ACTION_GET_DEVICE_STATUS = 15;
    public static final int ACTION_POSITION_SINGLE = 18;
    public static final int ACTION_REBOOT_DEVICE = 20;
    public static final int ACTION_GET_VERSION = 21;
    public static final int ACTION_SET_INDICATOR = 37;
    public static final int ACTION_GET_MODEM_STATUS = 97;
    public static final int ACTION_UNLOCK_MOTOR = 105;
    public static final int ACTION_LOCK_MOTOR = 107;

    /**
     * A single MQTT publish produced by a Traccar command.
     */
    public record Frame(int action, JsonObject payload) {
    }

    private FitriderCommandSet() {
    }

    private static Frame frame(int action) {
        return new Frame(action, Json.createObjectBuilder().add("a", action).build());
    }

    private static Frame frame(int action, String key, int value) {
        return new Frame(action, Json.createObjectBuilder().add("a", action).add(key, value).build());
    }

    /**
     * Multi-message commands, sent in order. Power and the motor immobilizer are separate
     * operations on this hardware, so both frames are required.
     */
    public static List<Frame> sequence(String commandType) {
        return switch (commandType) {
            case Command.TYPE_ENGINE_STOP -> List.of(
                    frame(ACTION_LOCK_MOTOR),
                    frame(ACTION_POWER_OFF));
            case Command.TYPE_ENGINE_RESUME -> List.of(
                    frame(ACTION_UNLOCK_MOTOR),
                    frame(ACTION_POWER_ON));
            default -> null;
        };
    }

    /**
     * Single-message commands. Custom payloads are handled by the encoder because they carry an
     * arbitrary action chosen by the caller.
     */
    public static Frame single(Command command) {
        return switch (command.getType()) {
            case Command.TYPE_ENGINE_STOP -> frame(ACTION_LOCK_MOTOR);
            case Command.TYPE_ENGINE_RESUME -> frame(ACTION_UNLOCK_MOTOR);
            case Command.TYPE_POSITION_SINGLE -> frame(ACTION_POSITION_SINGLE);
            case Command.TYPE_POWER_OFF -> frame(ACTION_POWER_OFF);
            case Command.TYPE_REBOOT_DEVICE -> frame(ACTION_REBOOT_DEVICE);
            case Command.TYPE_GET_DEVICE_STATUS -> frame(ACTION_GET_DEVICE_STATUS);
            case Command.TYPE_GET_VERSION -> frame(ACTION_GET_VERSION);
            case Command.TYPE_GET_MODEM_STATUS -> frame(ACTION_GET_MODEM_STATUS);
            case Command.TYPE_SET_INDICATOR -> frame(
                    ACTION_SET_INDICATOR, "d", command.getBoolean(Command.KEY_ENABLE) ? 1 : 0);
            case Command.TYPE_SET_SPEED_LIMIT -> {
                int speed = command.getInteger(Command.KEY_DATA);
                yield speed >= 0 && speed <= 30 ? frame(ACTION_SET_SPEED_LIMIT, "k", 2000 + speed) : null;
            }
            default -> null;
        };
    }

    public static List<String> supportedDataCommands() {
        return List.of(
                Command.TYPE_CUSTOM,
                Command.TYPE_ENGINE_STOP,
                Command.TYPE_ENGINE_RESUME,
                Command.TYPE_POSITION_SINGLE,
                Command.TYPE_POWER_OFF,
                Command.TYPE_REBOOT_DEVICE,
                Command.TYPE_GET_DEVICE_STATUS,
                Command.TYPE_GET_VERSION,
                Command.TYPE_GET_MODEM_STATUS,
                Command.TYPE_SET_INDICATOR,
                Command.TYPE_SET_SPEED_LIMIT);
    }

    public static MqttQoS qos(int action) {
        return action == ACTION_POWER_OFF
                || action == ACTION_SET_SPEED_LIMIT
                ? MqttQoS.AT_LEAST_ONCE : MqttQoS.AT_MOST_ONCE;
    }

}
