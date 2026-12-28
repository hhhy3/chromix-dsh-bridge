// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.bridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Loads the page-side command bundle from the module resources. */
final class BridgePageScripts {
    private static volatile String cached;

    private BridgePageScripts() { }

    static String bundle() throws IOException {
        String value = cached;
        if (value != null) return value;
        synchronized (BridgePageScripts.class) {
            if (cached != null) return cached;
            try (InputStream input = BridgePageScripts.class.getResourceAsStream(
                    "/io/github/chromix/bridge/page.js")) {
                if (input == null) throw new IOException("缺少页面桥接脚本资源");
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                cached = output.toString(StandardCharsets.UTF_8.name());
                return cached;
            }
        }
    }
}
