/*
 * Copyright 2027 Massimiliano Licchiello
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package it.maxdev.pcbminieditor.util;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

public final class NumberUtils {

    private NumberUtils() {}

    public static String floatInvariant(double value, int decimals) {
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.US);
        StringBuilder pattern = new StringBuilder("0");
        if (decimals > 0) {
            pattern.append('.');
            for (int i = 0; i < decimals; i++) {
                pattern.append('0');
            }
        }
        return new DecimalFormat(pattern.toString(), symbols).format(value);
    }

    public static String fmt(double value) {
        return floatInvariant(value, 2);
    }

    public static double parseInvariantFloatDef(String s, double defValue) {
        if (s == null) return defValue;
        s = s.trim();
        if (s.isEmpty()) return defValue;
        s = s.replace(',', '.');
        try {
            return Double.parseDouble(s);
        } catch (Exception ex) {
            return defValue;
        }
    }

    public static int parseIntDef(String s, int defValue) {
        if (s == null || s.trim().isEmpty()) return defValue;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception ex) {
            return defValue;
        }
    }

    public static boolean parseBoolDef(String s, boolean defValue) {
        if (s == null || s.trim().isEmpty()) return defValue;
        String v = s.trim().toUpperCase(Locale.ROOT);
        return v.equals("1") || v.equals("TRUE") || v.equals("YES");
    }

    public static String twoDigits(int value) {
        return value < 10 ? "0" + value : String.valueOf(value);
    }
}