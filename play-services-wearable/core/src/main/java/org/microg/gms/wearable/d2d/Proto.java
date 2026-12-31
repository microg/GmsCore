/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable.d2d;

import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Small bounded wire codec for the flat UKEY2/SecureMessage protobuf records. */
final class Proto {
    private final byte[] data;
    private final List<Field> fields = new ArrayList<>();

    private Proto(byte[] data) {
        this.data = data;
    }

    static Proto parse(byte[] data, int maximum) throws GeneralSecurityException {
        if (data == null || data.length > maximum) throw invalid();
        Proto result = new Proto(data);
        int[] cursor = {0};
        while (cursor[0] < data.length) {
            if (result.fields.size() >= 128) throw invalid();
            long tag = varint(data, cursor);
            if (tag <= 0 || tag > 0xffffffffL || (tag >>> 3) == 0) throw invalid();
            int wire = (int) tag & 7;
            int number = (int) (tag >>> 3);
            long value = 0;
            int start = cursor[0];
            int length = 0;
            switch (wire) {
                case 0:
                    value = varint(data, cursor);
                    break;
                case 1:
                    length = 8;
                    break;
                case 2:
                    long size = varint(data, cursor);
                    if (size < 0 || size > data.length - cursor[0]) throw invalid();
                    start = cursor[0];
                    length = (int) size;
                    break;
                case 5:
                    length = 4;
                    break;
                default:
                    throw invalid();
            }
            if (length > data.length - cursor[0]) throw invalid();
            cursor[0] += length;
            result.fields.add(new Field(number, wire, start, length, value));
        }
        return result;
    }

    private static long varint(byte[] data, int[] cursor) throws GeneralSecurityException {
        long value = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (cursor[0] == data.length) throw invalid();
            int current = data[cursor[0]++] & 0xff;
            if (shift == 63 && (current & 0xfe) != 0) throw invalid();
            value |= (long) (current & 0x7f) << shift;
            if ((current & 0x80) == 0) return value;
        }
        throw invalid();
    }

    boolean has(int number) {
        for (Field field : fields) if (field.number == number) return true;
        return false;
    }

    long number(int number) throws GeneralSecurityException {
        return one(number, 0).value;
    }

    long numberOr(int number, long fallback) throws GeneralSecurityException {
        return has(number) ? number(number) : fallback;
    }

    byte[] bytes(int number) throws GeneralSecurityException {
        return copy(one(number, 2));
    }

    List<byte[]> repeatedBytes(int number) throws GeneralSecurityException {
        List<byte[]> result = new ArrayList<>();
        for (Field field : fields) {
            if (field.number == number) {
                if (field.wire != 2) throw invalid();
                result.add(copy(field));
            }
        }
        return result;
    }

    private Field one(int number, int wire) throws GeneralSecurityException {
        Field result = null;
        for (Field field : fields) {
            if (field.number == number) {
                if (result != null || field.wire != wire) throw invalid();
                result = field;
            }
        }
        if (result == null) throw invalid();
        return result;
    }

    private byte[] copy(Field field) {
        return Arrays.copyOfRange(data, field.start, field.start + field.length);
    }

    static Builder message() {
        return new Builder();
    }

    private static GeneralSecurityException invalid() {
        return new GeneralSecurityException("Malformed protocol record");
    }

    private static final class Field {
        final int number;
        final int wire;
        final int start;
        final int length;
        final long value;

        Field(int number, int wire, int start, int length, long value) {
            this.number = number;
            this.wire = wire;
            this.start = start;
            this.length = length;
            this.value = value;
        }
    }

    static final class Builder {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Builder number(int number, long value) {
            varint((long) number << 3);
            varint(value);
            return this;
        }

        Builder bytes(int number, byte[] value) {
            varint(((long) number << 3) | 2);
            varint(value.length);
            out.write(value, 0, value.length);
            return this;
        }

        private void varint(long value) {
            while ((value & ~0x7fL) != 0) {
                out.write(((int) value & 0x7f) | 0x80);
                value >>>= 7;
            }
            out.write((int) value);
        }

        byte[] encode() {
            return out.toByteArray();
        }
    }
}
