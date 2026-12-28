package com.dantedml.grabadora;

import android.content.Context;
import android.content.SharedPreferences;

class Config {
    static final int BOTH = 0, MIC_ONLY = 1, INTERNAL_ONLY = 2, NONE = 3;
    static final int HORIZONTAL = 0, VERTICAL = 1, ADAPTIVE = 2;

    static SharedPreferences of(Context c) {
        return c.getSharedPreferences("alterego", Context.MODE_PRIVATE);
    }
}
