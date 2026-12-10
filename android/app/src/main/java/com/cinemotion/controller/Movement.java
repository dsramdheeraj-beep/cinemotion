package com.cinemotion.controller;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

record Movement(int yaw, int pitch, int roll, int duration, Mode mode, int waitTicks) {
    static final int MAX_STEPS = 100;
    static final int MAX_WAIT_TICKS = 6000;

    enum Mode {
        RELATIVE("Relative", 0x04), ABSOLUTE("Absolute", 0x05), SPEED("Speed", 0x80);

        final String label;
        final int wireValue;

        Mode(String label, int wireValue) {
            this.label = label;
            this.wireValue = wireValue;
        }

        @Override public String toString() {
            return label;
        }
    }

    Movement {
        if (Math.abs((long) yaw) > 1800 || Math.abs((long) pitch) > 1800
                || Math.abs((long) roll) > 1800 || duration < 1 || duration > 255
                || waitTicks < 0 || waitTicks > MAX_WAIT_TICKS || mode == null) {
            throw new IllegalArgumentException("Movement values are out of range.");
        }
    }

    Movement withWait(int ticks) {
        return new Movement(yaw, pitch, roll, duration, mode, ticks);
    }

    long durationMs() { return duration * 100L; }
    long waitMs() { return waitTicks * 100L; }

    String description() {
        String units = mode == Mode.SPEED ? "°/s" : "°";
        return mode.label + " · " + (duration / 10.0) + " s\n"
                + "Yaw " + yaw / 10.0 + " · Pitch " + pitch / 10.0
                + " · Roll " + roll / 10.0 + " " + units
                + (waitTicks > 0 ? "\nWait " + waitTicks / 10.0 + " s before move" : "");
    }

    static JSONArray encode(List<Movement> steps) throws JSONException {
        JSONArray result = new JSONArray();
        for (Movement step : steps) {
            result.put(new JSONObject().put("yaw", step.yaw).put("pitch", step.pitch)
                    .put("roll", step.roll).put("duration", step.duration)
                    .put("mode", step.mode.name()).put("wait", step.waitTicks));
        }
        return result;
    }

    static List<Movement> decode(JSONArray array) throws JSONException {
        if (array.length() > MAX_STEPS) throw new JSONException("Too many steps");
        List<Movement> result = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject step = array.getJSONObject(i);
            result.add(new Movement(step.getInt("yaw"), step.getInt("pitch"), step.getInt("roll"),
                    step.getInt("duration"), Mode.valueOf(step.getString("mode")), step.getInt("wait")));
        }
        return result;
    }
}
