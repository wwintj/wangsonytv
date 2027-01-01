package com.google.android.datatransport.cct;

import com.google.android.datatransport.Encoding;
import com.google.android.datatransport.runtime.Destination;
import java.util.*;

/** See {@link com.google.android.datatransport.runtime.TransportRuntime}. */
public final class CCTDestination implements Destination {
    public static final CCTDestination INSTANCE = new CCTDestination();
    public Set<Encoding> getSupportedEncodings() { return Collections.singleton(Encoding.of("proto")); }
    @Override public String getName() { return "none"; }
    @Override public byte[] getExtras() { return new byte[0]; }
}
