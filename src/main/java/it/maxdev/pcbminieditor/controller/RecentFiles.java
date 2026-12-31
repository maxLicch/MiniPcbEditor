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
package it.maxdev.pcbminieditor.controller;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Ultimi progetti aperti, dal più recente, un percorso per riga in {@code ~/.minipcbeditor/recent.txt}.
 * L'elenco si rilegge a ogni uso: due finestre dell'editor aperte insieme non si cancellano le voci a vicenda.
 */
public final class RecentFiles {

    public static final int MAX = 5;

    private final Path store;

    public RecentFiles(Path store) { this.store = store; }

    public static RecentFiles standard() {
        return new RecentFiles(Path.of(System.getProperty("user.home"), ".minipcbeditor", "recent.txt"));
    }

    public List<File> list() {
        List<File> out = new ArrayList<>();
        if (!Files.isRegularFile(store)) return out;
        try {
            for (String line : Files.readAllLines(store, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                File f = new File(line.strip());
                if (!out.contains(f)) out.add(f);        // in Windows File non distingue maiuscole e minuscole
                if (out.size() == MAX) break;
            }
        } catch (IOException ex) { System.err.println("Cannot read " + store + ": " + ex.getMessage()); }
        return out;
    }

    /** Porta il file in cima all'elenco. */
    public void add(File file) {
        List<File> files = list();
        File f = file.toPath().toAbsolutePath().normalize().toFile();
        files.remove(f);
        files.add(0, f);
        write(files.size() > MAX ? files.subList(0, MAX) : files);
    }

    public void remove(File file) {
        List<File> files = list();
        if (files.remove(file)) write(files);
    }

    /** Un errore qui non deve impedire di aprire o salvare il progetto. */
    private void write(List<File> files) {
        try {
            Files.createDirectories(store.toAbsolutePath().getParent());
            Path tmp = store.resolveSibling(store.getFileName() + ".tmp");
            Files.write(tmp, files.stream().map(File::getPath).toList(), StandardCharsets.UTF_8);
            Files.move(tmp, store, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) { System.err.println("Cannot write " + store + ": " + ex.getMessage()); }
    }
}
