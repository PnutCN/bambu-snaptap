// SPDX-License-Identifier: GPL-3.0-or-later
package com.google.android.datatransport;

public final class Event {
    private static final Event IGNORED = new Event();

    public static Event ofData(Object value) { return IGNORED; }
    public static Event ofTelemetry(Object value) { return IGNORED; }
}
