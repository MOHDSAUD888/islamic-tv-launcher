package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Which of the Live Satellite map's layers are on. The owner's choice from the Map Layers menu is kept in
 * preferences, so the screensaver shows what was picked in the app; config.xml's sat_* values are the defaults.
 */
final class SatLayers {

    static final String RADAR = "radar", WIND = "wind", FIRES = "fires", HEAT = "heat", STORMS = "storms",
            TEMPS = "temps", GRID = "grid";
    /** The menu's order, with the names it shows. */
    static final String[] KEYS = {RADAR, WIND, FIRES, HEAT, STORMS, TEMPS, GRID};
    static final String[] NAMES = {"Radar", "Wind Animation", "Active Fires", "Heat Spots", "Tropical Systems",
            "Temperatures", "Coordinate Grid"};

    private final SharedPreferences prefs;
    private final Context context;

    SatLayers(Context context) {
        this.context = context.getApplicationContext();
        prefs = context.getSharedPreferences("satellite_layers", Context.MODE_PRIVATE);
    }

    boolean on(String key) {
        return prefs.getBoolean(key, fallback(key));
    }

    void set(String key, boolean on) {
        prefs.edit().putBoolean(key, on).apply();
    }

    private boolean fallback(String key) {
        int id;
        switch (key) {
            case RADAR: id = R.bool.sat_radar; break;
            case WIND: id = R.bool.sat_wind; break;
            case FIRES: id = R.bool.sat_fires; break;
            case HEAT: id = R.bool.sat_heat_spots; break;
            case STORMS: id = R.bool.sat_storms; break;
            case TEMPS: id = R.bool.sat_temperatures; break;
            default: id = R.bool.sat_grid; break;
        }
        return context.getResources().getBoolean(id);
    }
}
