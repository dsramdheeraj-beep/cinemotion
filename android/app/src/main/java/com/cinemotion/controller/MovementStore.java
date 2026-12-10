package com.cinemotion.controller;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class MovementStore {
    record Program(List<Movement> steps, int countdown) {}

    private final SharedPreferences preferences;

    MovementStore(Context context) {
        preferences = context.getSharedPreferences("movements", Context.MODE_PRIVATE);
    }

    List<Movement> draft() throws JSONException {
        return Movement.decode(new JSONArray(preferences.getString("draft", "[]")));
    }

    void updateDraft(List<Movement> steps) throws JSONException {
        preferences.edit().putString("draft", Movement.encode(steps).toString()).apply();
    }

    List<String> names() throws JSONException {
        List<String> names = new ArrayList<>();
        saved().keys().forEachRemaining(names::add);
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    Program load(String name) throws JSONException {
        JSONObject program = saved().getJSONObject(name);
        int seconds = program.getInt("countdown");
        if (seconds < 0 || seconds > 600) throw new JSONException("Invalid countdown");
        return new Program(Movement.decode(program.getJSONArray("steps")), seconds);
    }

    void save(String name, List<Movement> steps, int countdown) throws JSONException {
        JSONObject program = new JSONObject().put("steps", Movement.encode(steps)).put("countdown", countdown);
        JSONObject updated = saved().put(name, program);
        preferences.edit().putString("saved", updated.toString()).apply();
    }

    int countdown() { return preferences.getInt("countdown", 5); }

    void updateCountdown(int seconds) {
        preferences.edit().putInt("countdown", seconds).apply();
    }

    void delete(String name) throws JSONException {
        JSONObject updated = saved();
        updated.remove(name);
        preferences.edit().putString("saved", updated.toString()).apply();
    }

    private JSONObject saved() throws JSONException {
        return new JSONObject(preferences.getString("saved", "{}"));
    }
}
