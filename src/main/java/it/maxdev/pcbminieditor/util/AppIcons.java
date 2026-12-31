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

import javax.imageio.ImageIO;
import java.awt.Image;
import java.awt.Taskbar;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Icona dell'applicazione (barra delle applicazioni, angolo della finestra, Alt+Tab, dialog).
 * <p>
 * Le immagini stanno in {@code /it/maxdev/pcbminieditor/icons/app-<size>.png}: Windows sceglie da solo
 * la dimensione più adatta (16 px nel titolo, 32/48 px in taskbar e Alt+Tab, a seconda dello scaling DPI).
 * Se le risorse mancano (es. native-image senza metadata delle risorse) l'app parte comunque, senza icona.
 */
public final class AppIcons {

    private static final String BASE = "/it/maxdev/pcbminieditor/icons/app-";
    private static final int[] SIZES = {16, 20, 24, 32, 40, 48, 64, 128, 256};

    private static List<Image> cache;

    private AppIcons() { }

    /** Tutte le dimensioni disponibili, dalla più piccola alla più grande (caricate una sola volta). */
    public static synchronized List<Image> all() {
        if (cache != null) return cache;
        List<Image> list = new ArrayList<>();
        for (int size : SIZES) {
            try (InputStream in = AppIcons.class.getResourceAsStream(BASE + size + ".png")) {
                if (in == null) continue;
                BufferedImage img = ImageIO.read(in);
                if (img != null) list.add(img);
            } catch (Exception ex) {
                System.err.println("[AppIcons] icon " + size + "px not loaded: " + ex.getMessage());
            }
        }
        if (list.isEmpty()) System.err.println("[AppIcons] no icon found in resources");
        cache = Collections.unmodifiableList(list);
        return cache;
    }

    /** Imposta l'icona su una finestra (i dialog con questo owner la ereditano). */
    public static void install(Window window) {
        List<Image> images = all();
        if (images.isEmpty() || window == null) return;
        window.setIconImages(images);
        // Dock di macOS / taskbar dove supportato; su Windows la funzione non è supportata e si salta.
        try {
            if (Taskbar.isTaskbarSupported()) {
                Taskbar tb = Taskbar.getTaskbar();
                if (tb.isSupported(Taskbar.Feature.ICON_IMAGE)) tb.setIconImage(images.get(images.size() - 1));
            }
        } catch (Exception ignored) {
            // UnsupportedOperationException / SecurityException: non è un errore bloccante
        }
    }
}
