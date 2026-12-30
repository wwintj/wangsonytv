package com.home.tvlauncher;

import android.content.ComponentName;
import android.graphics.Bitmap;

/** One tile: an installed app, or a built-in entry whose key starts with "@". */
final class Item {
    static final String SETTINGS = "@settings", INPUTS = "@inputs", PREFS = "@prefs", MIRROR = "@mirror";

    final String key, label;
    final ComponentName component; // null for built-ins
    final boolean leanback;
    Bitmap art, artLarge; // at rest and selected, each at its exact pixel size

    Item(String key, String label, ComponentName component, boolean leanback) {
        this.key = key;
        this.label = label;
        this.component = component;
        this.leanback = leanback;
    }
}
