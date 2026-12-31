/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class TransferPayloadTest {
    @Test public void targetAuthenticationFailureEndsTransferInsteadOfWaitingForAnotherMessage() throws Exception {
        try {
            decode(new JSONObject().put("protocolVersion", 3).put("bootstrapState", 3)
                    .put("deviceStatus", new JSONObject().put("errorCode", 10704)));
            fail("Terminal target failure must not return to the receive loop");
        } catch (IOException expected) {
            assertEquals("Watch rejected account transfer (10704)", expected.getMessage());
        }
    }

    @Test public void targetFailureWithoutStatusStillEndsTransfer() throws Exception {
        try {
            decode(new JSONObject().put("protocolVersion", 3).put("bootstrapState", 3));
            fail("A missing optional status must not turn failure into a nonterminal state");
        } catch (IOException expected) {
            assertEquals("Watch rejected account transfer (10564)", expected.getMessage());
        }
    }

    @Test public void canceledAndWrongVersionPayloadsAreRejected() throws Exception {
        for (JSONObject value : new JSONObject[]{
                new JSONObject().put("protocolVersion", 3).put("bootstrapState", 1),
                new JSONObject().put("protocolVersion", 2), new JSONObject()}) {
            try { decode(value); fail("Invalid or canceled transfer must end"); }
            catch (IOException expected) { assertEquals("Invalid or canceled transfer", expected.getMessage()); }
        }
    }

    @Test public void ongoingAndCompletionPayloadsRetainTheirContents() throws Exception {
        for (int state : new int[]{-1, 2, 5, 6}) {
            JSONObject value = new JSONObject().put("protocolVersion", 3).put("bootstrapState", state)
                    .put("secondDeviceAuthPayload", new JSONObject());
            JSONObject parsed = decode(value);
            assertEquals(state, parsed.getInt("bootstrapState"));
            assertTrue(parsed.has("secondDeviceAuthPayload"));
        }
    }

    private static JSONObject decode(JSONObject value) throws Exception {
        return TransferPayload.decode(value.toString().getBytes(StandardCharsets.UTF_8));
    }
}
