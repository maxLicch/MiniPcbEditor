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

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** Nome, versione, build, autore e licenza dell'applicazione, letti da {@code version.properties}; la versione dal {@code pom.xml}. */
public final class AppInfo {

    private static final String RESOURCE = "/it/maxdev/pcbminieditor/version.properties";
    private static final String BUILD_RESOURCE = "/it/maxdev/pcbminieditor/build.properties";
    private static final String POM = "/it/maxdev/pcbminieditor/pom.xml";
    private static final Properties DATA = load(RESOURCE, true);
    private static final Properties BUILD = load(BUILD_RESOURCE, false);   // contatore locale: può mancare
    private static final Map<String, String> DEPENDENCIES = new HashMap<>();      // prima di VERSION, che la riempie
    private static final String VERSION = readVersion();

    private AppInfo() { }

    public static String name()    { return DATA.getProperty("app.name", "MiniPcbEditor").trim(); }
    public static String version() { return VERSION; }
    /** Numero di build locale; vuoto se manca build.properties (per esempio in un clone del repository). */
    public static String build()   { return BUILD.getProperty("app.build", "").trim(); }
    public static boolean hasBuild() { return !build().isEmpty(); }
    public static String author()  { return DATA.getProperty("app.author", "").trim(); }

    /** Per esempio "© 2027 Nome Cognome": l'anno è app.copyright. */
    public static String copyright() { return ("\u00a9 " + DATA.getProperty("app.copyright", "").trim() + " " + author()).replace("  ", " "); }

    public static String license() { return DATA.getProperty("app.license", "").trim(); }

    /** Componente di terzi mostrato in Informazioni; {@code name} comprende la versione. */
    public record Library(String name, String license, String site) { }

    /** Una dipendenza nuova nel pom.xml va aggiunta anche qui e nel file NOTICE. */
    public static List<Library> libraries() {
        List<Library> out = new ArrayList<>();
        out.add(new Library(("FlatLaf " + DEPENDENCIES.getOrDefault("flatlaf", "")).trim(), "Apache License 2.0", "formdev.com/flatlaf"));
        out.add(new Library(("jSerialComm " + DEPENDENCIES.getOrDefault("jSerialComm", "")).trim(), "Apache License 2.0", "fazecast.github.io/jSerialComm"));
        out.add(new Library("DejaVu Fonts", "Bitstream Vera / Arev License", "dejavu-fonts.github.io"));     // contorni delle scritte incise
        // Solo nell'eseguibile nativo: contiene parti di GraalVM, che la versione Java invece usa dall'esterno
        if (System.getProperty("org.graalvm.nativeimage.imagecode") != null) {
            String runtime = System.getProperty("java.vendor.version", "GraalVM").replaceFirst("\\+.*", "");
            out.add(new Library(runtime, runtime.contains(" CE ") ? "GPL 2 + Classpath Exception" : "GraalVM Free Terms (GFTC)", "graalvm.org"));
        }
        return out;
    }

    /**
     * {@code <version>} del progetto (non quelle dei plugin, più interne); "0.4-beta" diventa "0.4 beta".
     * Riempie anche {@link #DEPENDENCIES}: artifactId e versione delle librerie.
     */
    private static String readVersion() {
        String version = "?";
        try (InputStream in = AppInfo.class.getResourceAsStream(POM)) {
            if (in == null) { System.err.println("[AppInfo] missing resource " + POM); return version; }
            XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            XMLStreamReader xml = factory.createXMLStreamReader(in);
            int depth = 0;
            String section = "", artifact = "";
            while (xml.hasNext()) {
                int event = xml.next();
                if (event == XMLStreamConstants.END_ELEMENT) depth--;
                if (event != XMLStreamConstants.START_ELEMENT) continue;
                depth++;
                String name = xml.getLocalName();
                if (depth == 2) section = name;
                boolean library = depth == 4 && section.equals("dependencies");
                if (!(depth == 2 && name.equals("version")) && !(library && (name.equals("artifactId") || name.equals("version")))) continue;
                String text = xml.getElementText().trim();      // arriva fino al tag di chiusura
                depth--;
                if (!library) version = text.replace('-', ' ');
                else if (name.equals("artifactId")) artifact = text;
                else DEPENDENCIES.put(artifact, text);
            }
        } catch (IOException | XMLStreamException ex) {
            System.err.println("[AppInfo] " + POM + " not readable: " + ex.getMessage());
        }
        return version;
    }

    private static Properties load(String resource, boolean required) {
        Properties p = new Properties();
        try (InputStream in = AppInfo.class.getResourceAsStream(resource)) {
            if (in == null) { if (required) System.err.println("[AppInfo] missing resource " + resource); }
            else p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException ex) {
            System.err.println("[AppInfo] " + resource + " not loaded: " + ex.getMessage());
        }
        return p;
    }
}
