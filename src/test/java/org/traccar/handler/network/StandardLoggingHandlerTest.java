package org.traccar.handler.network;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class StandardLoggingHandlerTest {

    @Test
    public void testFitriderPayloadRedacted() {
        var handler = new StandardLoggingHandler("fitrider");
        var data = Unpooled.copiedBuffer(
                "CONNECT username=user password=secret", StandardCharsets.US_ASCII);
        assertEquals("MQTT frame redacted", handler.getData(data));
        data.release();
    }

}
