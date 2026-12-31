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
package it.maxdev.pcbminieditor.cnc;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;

/**
 * Barra in fondo alla finestra con l'esito dell'ultimo comando. Non interrompe il lavoro: al posto delle finestre di
 * errore, che durante il jog coprirebbero i comandi. Da usare sull'EDT.
 */
public final class MessageBar extends JPanel {

    private static final Color OK = new Color(24, 110, 66), ERROR = new Color(190, 40, 40), INFO = new Color(70, 80, 95);

    private final JLabel text = new JLabel(" "), time = new JLabel(" ");

    public MessageBar() {
        super(new BorderLayout(12, 0));
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(205, 210, 218)), new EmptyBorder(6, 12, 6, 12)));
        text.setFont(text.getFont().deriveFont(Font.BOLD, 13f));
        // Un messaggio lungo viene troncato (resta intero nel suggerimento) senza allargare la finestra
        text.setMinimumSize(new Dimension(10, 18));
        text.setPreferredSize(new Dimension(10, 18));
        add(text, BorderLayout.CENTER);
        add(time, BorderLayout.EAST);
    }

    public void ok(String message)    { show("✔ ", message, OK, new Color(226, 242, 232)); }
    public void info(String message)  { show("● ", message, INFO, new Color(236, 239, 244)); }
    public void error(String message) { show("✖ ", message, Color.WHITE, ERROR); }

    public String message() { return text.getText(); }

    private void show(String mark, String message, Color fore, Color back) {
        String line = message.replaceAll("\\s*\\R\\s*", " ");
        text.setText(mark + line);
        text.setToolTipText(line);
        text.setForeground(fore);
        // L'ora fa notare anche due esiti uguali di seguito
        time.setText(LocalTime.now().truncatedTo(ChronoUnit.SECONDS).toString());
        time.setForeground(fore);
        setBackground(back);
    }
}
