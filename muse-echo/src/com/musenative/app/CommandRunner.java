package com.musenative.app;

import org.json.JSONException;
import org.json.JSONObject;

/** The commands this device offers its Muse. */
interface CommandRunner {
    /** For commands_v2 of link.register. */
    JSONObject specs() throws JSONException;

    /** Never throws: {"ok":true,"payload":{...}} or {"ok":false,"error":"one sentence"}. */
    JSONObject run(String command, JSONObject params);
}
