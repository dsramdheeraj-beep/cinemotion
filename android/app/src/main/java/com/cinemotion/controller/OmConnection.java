package com.cinemotion.controller;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;
import android.os.Build;
import android.os.Handler;

import java.util.Arrays;

/** Owns a single GATT session. All state and callbacks are serialized on the supplied handler. */
@SuppressLint("MissingPermission") // The activity requests Nearby Devices before starting a session.
final class OmConnection {
    interface Listener {
        void connected();
        void connectionFailed(String message);
    }

    private static final int CHUNK_SIZE = 20;
    private final Handler handler;
    private final Listener listener;
    private final Runnable connectionTimeout = () -> fail("Gimbal connection timed out.");
    private final Runnable writeTimeout = () -> fail("Bluetooth write timed out.");

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic write;
    private int writeType;
    private byte[] packet;
    private int offset;
    private Runnable written;

    OmConnection(Handler handler, Listener listener) {
        this.handler = handler;
        this.listener = listener;
    }

    void connect(Context context, BluetoothDevice device) {
        close();
        try {
            gatt = device.connectGatt(context, false, callbacks, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                fail("Could not open the Bluetooth connection.");
                return;
            }
            handler.postDelayed(connectionTimeout, 15000);
        } catch (RuntimeException error) {
            fail("Could not connect. Check Bluetooth and Nearby Devices access.");
        }
    }

    void send(byte[] bytes, Runnable completion) {
        if (gatt == null || write == null || packet != null) {
            fail("Bluetooth is not ready to send a move.");
            return;
        }
        packet = bytes;
        offset = 0;
        written = completion;
        writeChunk();
    }

    @SuppressWarnings("deprecation")
    private void writeChunk() {
        int end = Math.min(offset + CHUNK_SIZE, packet.length);
        byte[] chunk = Arrays.copyOfRange(packet, offset, end);
        try {
            boolean accepted;
            if (Build.VERSION.SDK_INT >= 33) {
                accepted = gatt.writeCharacteristic(write, chunk, writeType) == BluetoothStatusCodes.SUCCESS;
            } else {
                write.setWriteType(writeType);
                write.setValue(chunk);
                accepted = gatt.writeCharacteristic(write);
            }
            if (!accepted) {
                fail("Gimbal write could not start.");
                return;
            }
            offset = end;
            handler.postDelayed(writeTimeout, 5000);
        } catch (RuntimeException error) {
            fail("Bluetooth was interrupted while sending a move.");
        }
    }

    private void fail(String message) {
        close();
        listener.connectionFailed(message);
    }

    void close() {
        handler.removeCallbacks(connectionTimeout);
        handler.removeCallbacks(writeTimeout);
        BluetoothGatt closing = gatt;
        gatt = null;
        write = null;
        packet = null;
        written = null;
        if (closing != null) {
            try {
                closing.close();
            } catch (SecurityException ignored) {
                // Android revokes Bluetooth access independently of the session.
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void configure(BluetoothGatt session) {
        BluetoothGattService service = session.getService(OmProtocol.SERVICE);
        if (service == null) {
            fail("This device does not expose the OM Research Bluetooth service.");
            return;
        }
        write = service.getCharacteristic(OmProtocol.WRITE);
        BluetoothGattCharacteristic notify = service.getCharacteristic(OmProtocol.NOTIFY);
        BluetoothGattDescriptor descriptor = notify == null ? null
                : notify.getDescriptor(OmProtocol.CLIENT_CONFIGURATION);
        if (write == null || descriptor == null) {
            fail("The OM Research Bluetooth characteristics are missing.");
            return;
        }
        int properties = write.getProperties();
        if ((properties & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
            writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
        } else if ((properties & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
        } else {
            fail("This device does not accept OM Research motion commands.");
            return;
        }
        byte[] value = (notify.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
        try {
            if (!session.setCharacteristicNotification(notify, true)) {
                fail("Could not enable gimbal notifications.");
                return;
            }
            boolean accepted;
            if (Build.VERSION.SDK_INT >= 33) {
                accepted = session.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS;
            } else {
                descriptor.setValue(value);
                accepted = session.writeDescriptor(descriptor);
            }
            if (!accepted) fail("Could not subscribe to gimbal notifications.");
        } catch (RuntimeException error) {
            fail("Bluetooth access was interrupted during setup.");
        }
    }

    private final BluetoothGattCallback callbacks = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt session, int status, int state) {
            handler.post(() -> {
                if (gatt != session) return;
                if (status != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                    fail("Gimbal disconnected (Bluetooth status " + status + ").");
                } else if (state == BluetoothProfile.STATE_CONNECTED) {
                    try {
                        if (!session.discoverServices()) fail("Could not discover gimbal services.");
                    } catch (RuntimeException error) {
                        fail("Bluetooth access was interrupted during discovery.");
                    }
                }
            });
        }

        @Override public void onServicesDiscovered(BluetoothGatt session, int status) {
            handler.post(() -> {
                if (gatt != session) return;
                if (status == BluetoothGatt.GATT_SUCCESS) configure(session);
                else fail("Gimbal service discovery failed (status " + status + ").");
            });
        }

        @Override public void onDescriptorWrite(BluetoothGatt session, BluetoothGattDescriptor descriptor, int status) {
            handler.post(() -> {
                if (gatt != session || !OmProtocol.CLIENT_CONFIGURATION.equals(descriptor.getUuid())) return;
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    handler.removeCallbacks(connectionTimeout);
                    listener.connected();
                } else {
                    fail("Gimbal notification setup failed (status " + status + ").");
                }
            });
        }

        @Override public void onCharacteristicWrite(BluetoothGatt session, BluetoothGattCharacteristic characteristic,
                                                    int status) {
            handler.post(() -> {
                if (gatt != session || packet == null || !OmProtocol.WRITE.equals(characteristic.getUuid())) return;
                handler.removeCallbacks(writeTimeout);
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail("Gimbal write failed (status " + status + ").");
                } else if (offset < packet.length) {
                    writeChunk();
                } else {
                    Runnable completion = written;
                    packet = null;
                    written = null;
                    completion.run();
                }
            });
        }
    };
}
