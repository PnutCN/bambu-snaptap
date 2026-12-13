// SPDX-License-Identifier: GPL-3.0-or-later
package com.google.android.datatransport;

public interface TransportFactory {
    Transport getTransport(String name, Class<?> type, Encoding encoding, Transformer transformer);
}
