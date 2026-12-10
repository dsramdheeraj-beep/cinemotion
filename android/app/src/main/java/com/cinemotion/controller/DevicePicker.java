package com.cinemotion.controller;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.os.Handler;
import android.os.Looper;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@SuppressLint("MissingPermission")
final class DevicePicker {
    interface Selection {
        void select(BluetoothDevice device, String name);
    }

    private record Device(BluetoothDevice bluetooth, String name) {}

    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Device> devices = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private final Runnable timeout = this::scanFinished;
    private BluetoothLeScanner scanner;
    private AlertDialog dialog;
    private ScanCallback callback;

    DevicePicker(Activity activity) { this.activity = activity; }

    void open(BluetoothAdapter adapter, String filter, Selection onSelect) {
        close();
        try {
            scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
        } catch (SecurityException error) {
            scanner = null;
        }
        if (scanner == null) {
            Toast.makeText(activity, "Turn on Bluetooth to find a gimbal.", Toast.LENGTH_LONG).show();
            return;
        }

        devices.clear();
        seen.clear();
        ArrayAdapter<String> rows = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
        dialog = new AlertDialog.Builder(activity)
                .setTitle("Scanning for gimbals…")
                .setAdapter(rows, (unused, index) -> {
                    Device selected = devices.get(index);
                    onSelect.select(selected.bluetooth(), selected.name());
                })
                .setNegativeButton("Close", null)
                .create();
        dialog.setOnDismissListener(unused -> close());
        dialog.show();
        String query = filter.toLowerCase(Locale.ROOT);
        callback = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult result) {
                handler.post(() -> {
                    if (callback != this || dialog == null) return;
                    BluetoothDevice device = result.getDevice();
                    String name = result.getScanRecord() == null ? null : result.getScanRecord().getDeviceName();
                    try {
                        if (name == null) name = device.getName();
                    } catch (SecurityException error) {
                        stopScan();
                        dialog.setTitle("Nearby Devices permission was revoked");
                        return;
                    }
                    if (name == null) name = "Unnamed BLE device";
                    if (!name.toLowerCase(Locale.ROOT).contains(query) || !seen.add(device.getAddress())) return;
                    devices.add(new Device(device, name));
                    rows.add(name + "\n" + device.getAddress());
                });
            }

            @Override public void onScanFailed(int error) {
                handler.post(() -> {
                    if (callback != this || dialog == null) return;
                    stopScan();
                    dialog.setTitle("Bluetooth scan failed (code " + error + ")");
                });
            }
        };
        try {
            scanner.startScan(callback);
            handler.postDelayed(timeout, 12000);
        } catch (RuntimeException error) {
            stopScan();
            dialog.setTitle("Could not scan. Check Bluetooth access.");
        }
    }

    private void scanFinished() {
        stopScan();
        if (dialog != null) dialog.setTitle(devices.isEmpty()
                ? "No matches. Clear the name filter to scan again." : "Select a gimbal");
    }

    private void stopScan() {
        handler.removeCallbacks(timeout);
        if (scanner != null && callback != null) {
            try {
                scanner.stopScan(callback);
            } catch (RuntimeException ignored) {
                // The scan has already ended if Bluetooth or its permission was turned off.
            }
        }
        callback = null;
        scanner = null;
    }

    void close() {
        stopScan();
        AlertDialog closing = dialog;
        dialog = null;
        if (closing != null) {
            closing.setOnDismissListener(null);
            closing.dismiss();
        }
    }
}
