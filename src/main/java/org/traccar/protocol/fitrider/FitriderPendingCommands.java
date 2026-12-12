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

import java.util.concurrent.ConcurrentHashMap;

/**
 * Correlates Fitrider acknowledgements with the typed command that was just sent.
 *
 * <p>The encoder calls {@link #set(long, String)} before publishing a power command. The
 * decoder calls {@link #resolve(long, int)} for every acknowledgement. Only an acknowledgement
 * that belongs to the pending command consumes the entry, so a late or unrelated frame cannot
 * flip the lock state.
 */
public final class FitriderPendingCommands {

    private static final long TIMEOUT_MS = 60_000L;

    private record Pending(String type, long expiry) {
    }

    private final ConcurrentHashMap<Long, Pending> pendingByDevice = new ConcurrentHashMap<>();

    public void set(long deviceId, String type) {
        pendingByDevice.put(deviceId, new Pending(type, System.currentTimeMillis() + TIMEOUT_MS));
    }

    /**
     * Returns the pending command type when the acknowledgement resolves it, otherwise null.
     * The entry is removed when the acknowledgement matches the pending command.
     *
     * <p>Motor lock/unlock acknowledgements (106/108) are handled unconditionally by
     * {@link FitriderAckSet}, so they do not need to consume the pending entry; only the
     * power acknowledgements attributed to an engine command do.
     */
    public String resolve(long deviceId, int action) {
        Pending pending = pendingByDevice.get(deviceId);
        if (pending == null) {
            return null;
        }
        if (System.currentTimeMillis() > pending.expiry()) {
            pendingByDevice.remove(deviceId);
            return null;
        }
        boolean matches = switch (action) {
            case FitriderAckSet.ACTION_POWER_ON_ACK -> Command.TYPE_ENGINE_RESUME.equals(pending.type());
            case FitriderAckSet.ACTION_POWER_OFF_ACK -> Command.TYPE_ENGINE_STOP.equals(pending.type());
            default -> false;
        };
        if (!matches) {
            return null;
        }
        pendingByDevice.remove(deviceId);
        return pending.type();
    }

    public void clear(long deviceId) {
        pendingByDevice.remove(deviceId);
    }

}
