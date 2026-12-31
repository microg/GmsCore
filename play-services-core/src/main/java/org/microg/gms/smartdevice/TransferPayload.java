/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice;

import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Validates a received bootstrap envelope before the service waits for more peer traffic. */
final class TransferPayload {
    static JSONObject decode(byte[] bytes) throws IOException, JSONException {
        JSONObject value = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        int state = value.optInt("bootstrapState");
        if (value.optInt("protocolVersion") != 3 || state == 1) {
            throw new IOException("Invalid or canceled transfer");
        }
        if (state == 3) {
            JSONObject status = value.optJSONObject("deviceStatus");
            int code = status == null ? 10564 : status.optInt("errorCode", 10564);
            throw new IOException("Watch rejected account transfer (" + code + ")");
        }
        return value;
    }

    private TransferPayload() {}
}
