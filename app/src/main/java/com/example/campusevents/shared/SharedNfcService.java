package com.example.campusevents.shared;

import android.nfc.cardemulation.HostApduService;
import android.os.Bundle;
import android.os.SystemClock;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class SharedNfcService extends HostApduService {
    static final byte[] SELECT = {0, (byte) 0xa4, 4, 0, 8, (byte) 0xf0, 0x43, 0x41, 0x4d, 0x50, 0x55, 0x53, 1, 0};
    private static volatile Pass current;

    static void open(long eventId, String token, long validForMillis) {
        byte[] payload = (eventId + ":" + token).getBytes(StandardCharsets.US_ASCII);
        byte[] response = Arrays.copyOf(payload, payload.length + 2);
        response[payload.length] = (byte) 0x90;
        current = new Pass(response, SystemClock.elapsedRealtime() + validForMillis);
    }

    static void close() { current = null; }

    @Override public byte[] processCommandApdu(byte[] command, Bundle extras) {
        Pass pass = current;
        if (!Arrays.equals(command, SELECT)) return new byte[]{0x6a, (byte) 0x82};
        if (pass == null || SystemClock.elapsedRealtime() >= pass.expiresAt) return new byte[]{0x69, (byte) 0x85};
        return pass.response;
    }

    @Override public void onDeactivated(int reason) {}

    private static final class Pass {
        final byte[] response;
        final long expiresAt;

        Pass(byte[] response, long expiresAt) {
            this.response = response;
            this.expiresAt = expiresAt;
        }
    }
}
