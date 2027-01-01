package com.google.android.datatransport.runtime;

import android.content.Context;
import com.google.android.datatransport.*;

/**
 * Takes the place of the library through which ML Kit reports usage statistics to Google. Everything handed to it is
 * dropped, and the code that would send it is not in the app at all.
 */
public final class TransportRuntime {
    private static final TransportRuntime NONE = new TransportRuntime();

    public static void initialize(Context c) { }
    public static TransportRuntime getInstance() { return NONE; }

    public TransportFactory newFactory(Destination d) {
        return new TransportFactory() {
            @Override public <T> Transport<T> getTransport(String n, Class<T> c, Transformer<T, byte[]> t) { return new Nowhere<>(); }
            @Override public <T> Transport<T> getTransport(String n, Class<T> c, Encoding e, Transformer<T, byte[]> t) { return new Nowhere<>(); }
        };
    }

    private static final class Nowhere<T> implements Transport<T> {
        @Override public void send(Event<T> e) { }
        @Override public void schedule(Event<T> e, TransportScheduleCallback done) { done.onSchedule(null); }
    }
}
