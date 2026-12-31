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

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.MessageFormat;
import java.util.MissingResourceException;
import java.util.Properties;
import java.util.ResourceBundle;
import java.util.Locale;

/**
 * Testi dell'interfaccia. Lingue: inglese (default, messages.properties), italiano (messages_it.properties),
 * spagnolo (messages_es.properties). La scelta è salvata in {@code ~/.minipcbeditor/app.properties}.
 */
public final class Messages {

    private static final String BUNDLE_NAME = "it.maxdev.pcbminieditor.i18n.messages";
    public static final String DEFAULT_LANGUAGE = "en";
    private static final String[] SUPPORTED = {"en", "it", "es"};

    // SUPPORTED deve restare dichiarato prima di language, che lo usa in readSavedLanguage().
    private static String language = readSavedLanguage();
    private static ResourceBundle bundle = load(language);

    private Messages() {}

    private static ResourceBundle load(String code) {
        // Senza il control "no fallback" Java userebbe la lingua di sistema: con Windows in italiano
        // sceglierebbe l'italiano anche quando l'utente ha chiesto l'inglese.
        ResourceBundle.Control control =
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT);
        try {
            return ResourceBundle.getBundle(BUNDLE_NAME, Locale.forLanguageTag(code), control);
        } catch (MissingResourceException e) {
            return ResourceBundle.getBundle(BUNDLE_NAME, Locale.ENGLISH, control);
        }
    }

    /**
     * Imposta la lingua anche per i testi di Java (Sì/No, Annulla, scelta file), che altrimenti seguono Windows.
     * Il formato dei numeri resta quello del sistema. Da chiamare prima di creare qualsiasi componente Swing.
     */
    public static void applyToJava() {
        Locale format = Locale.getDefault(Locale.Category.FORMAT);
        Locale.setDefault(Locale.forLanguageTag(language));
        Locale.setDefault(Locale.Category.FORMAT, format);
    }

    /** Codice della lingua in uso: en, it, es. */
    public static String language() { return language; }

    /** Cambia la lingua per questa sessione. Le finestre già costruite restano nella lingua precedente. */
    public static void setLanguage(String code) {
        String c = isSupported(code) ? code : DEFAULT_LANGUAGE;
        language = c;
        bundle = load(c);
    }

    /** Salva la lingua scelta: sarà usata al prossimo avvio. */
    public static void saveLanguage(String code) {
        String c = isSupported(code) ? code : DEFAULT_LANGUAGE;
        Properties p = new Properties();
        p.setProperty("language", c);
        File f = settingsFile();
        f.getParentFile().mkdirs();
        try (OutputStream out = new FileOutputStream(f)) {
            p.store(out, "MiniPcbEditor");
        } catch (IOException e) {
            System.err.println("Cannot save the language to " + f + ": " + e.getMessage());
        }
    }

    private static String readSavedLanguage() {
        File f = settingsFile();
        if (!f.isFile()) return DEFAULT_LANGUAGE;
        Properties p = new Properties();
        try (InputStream in = new FileInputStream(f)) {
            p.load(in);
        } catch (IOException e) {
            return DEFAULT_LANGUAGE;
        }
        String code = p.getProperty("language", DEFAULT_LANGUAGE).trim();
        return isSupported(code) ? code : DEFAULT_LANGUAGE;
    }

    private static boolean isSupported(String code) {
        if (code == null) return false;
        for (String s : SUPPORTED) if (s.equals(code)) return true;
        return false;
    }

    private static File settingsFile() {
        return new File(System.getProperty("user.home"),
                ".minipcbeditor" + File.separator + "app.properties");
    }

    public static String get(String key) {
        try {
            return bundle.getString(key);
        } catch (MissingResourceException e) {
            return '!' + key + '!';
        }
    }

    public static String get(String key, Object... args) {
        return MessageFormat.format(get(key), args);
    }
}
