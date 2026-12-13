// SPDX-License-Identifier: GPL-3.0-or-later
package com.google.android.datatransport.runtime;

import android.content.Context;
import com.google.android.datatransport.TransportFactory;

/**
 * Offline sink for the bundled ML Kit 16.0.1 logging ABI. The recognizer links these
 * types even when offline. Never retain context, transform, persist or send events.
 */
public final class TransportRuntime {
    private static final TransportRuntime INSTANCE = new TransportRuntime();

    public static void initialize(Context context) {}
    public static TransportRuntime getInstance() { return INSTANCE; }

    public TransportFactory newFactory(Destination destination) {
        return (name, type, encoding, transformer) -> event -> {};
    }
}
