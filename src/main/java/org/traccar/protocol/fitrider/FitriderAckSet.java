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

import org.traccar.model.Command;
import org.traccar.model.Position;

/**
 * Normalizes Fitrider acknowledgement actions into the standard Traccar attributes that the rest
 * of the platform (and fikachu-api) understands: {@code result}, {@code lock}, {@code ignition}.
 *
 * <p>Fitrider has two acknowledgement styles for the same physical operation. Power on/off is
 * acknowledged by actions 2 and 4, while the motor immobilizer is acknowledged by actions 106 and
 * 108. Firmware may send only one of the two, so {@link FitriderPendingCommands} correlates the
 * acknowledgement with the command that was just sent and the action table below provides a
 * deterministic fallback.
 */
public final class FitriderAckSet {

    public static final int ACTION_POWER_ON_ACK = 2;
    public static final int ACTION_POWER_OFF_ACK = 4;
    public static final int ACTION_CHAIN_LOCK_STATUS = 84;
    public static final int ACTION_UNLOCK_MOTOR_ACK = 106;
    public static final int ACTION_LOCK_MOTOR_ACK = 108;

    private FitriderAckSet() {
    }

    /**
     * Applies the acknowledgement semantics to a decoded position.
     *
     * @param position    decoded position for the acknowledgement
     * @param action      acknowledgement action
     * @param status      raw status value, if present
     * @param pendingType typed command that is waiting for an acknowledgement, or {@code null}
     * @return true when the action carries a lock/unlock confirmation
     */
    public static boolean apply(Position position, int action, Integer status, String pendingType) {
        switch (action) {
            case ACTION_POWER_ON_ACK -> {
                position.set(Position.KEY_IGNITION, true);
                if (Command.TYPE_ENGINE_RESUME.equals(pendingType)) {
                    setLockOnSuccess(position, false, status, Position.ALARM_UNLOCK);
                    return true;
                }
            }
            case ACTION_POWER_OFF_ACK -> {
                position.set(Position.KEY_IGNITION, false);
                if (Command.TYPE_ENGINE_STOP.equals(pendingType)) {
                    setLockOnSuccess(position, true, status, Position.ALARM_LOCK);
                    return true;
                }
            }
            case ACTION_UNLOCK_MOTOR_ACK -> {
                setLockOnSuccess(position, false, status, Position.ALARM_UNLOCK);
                return true;
            }
            case ACTION_LOCK_MOTOR_ACK -> {
                setLockOnSuccess(position, true, status, Position.ALARM_LOCK);
                return true;
            }
            case ACTION_CHAIN_LOCK_STATUS -> {
                if (status != null) {
                    position.set(Position.KEY_LOCK, status == 0);
                }
                return true;
            }
            default -> {
            }
        }
        return false;
    }

    /**
     * Whether the acknowledgement result should be exposed as a bare status value so that shared
     * command-result consumers can interpret it (0 = success, anything else = failure).
     */
    public static boolean hasStandardResult(int action, String pendingType) {
        return action == ACTION_CHAIN_LOCK_STATUS
                || action == ACTION_UNLOCK_MOTOR_ACK
                || action == ACTION_LOCK_MOTOR_ACK
                || (action == ACTION_POWER_ON_ACK && Command.TYPE_ENGINE_RESUME.equals(pendingType))
                || (action == ACTION_POWER_OFF_ACK && Command.TYPE_ENGINE_STOP.equals(pendingType));
    }

    private static void setLockOnSuccess(
            Position position, boolean locked, Integer status, String alarm) {
        if (status != null && status == 0) {
            position.set(Position.KEY_LOCK, locked);
            position.addAlarm(alarm);
        }
    }

}
