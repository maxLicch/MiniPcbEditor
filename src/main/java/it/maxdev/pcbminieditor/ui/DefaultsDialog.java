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
package it.maxdev.pcbminieditor.ui;

import it.maxdev.pcbminieditor.controller.ComponentDefaults;
import it.maxdev.pcbminieditor.util.Messages;
import it.maxdev.pcbminieditor.util.NumberUtils;
import it.maxdev.pcbminieditor.util.TextOutlines;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Finestra con i valori predefiniti di tutti i componenti. Salva su file e poi li consegna all'editor. */
public final class DefaultsDialog extends JDialog {

    private final List<JTextField> numbers = new ArrayList<>();
    private final JTextField roundRadius = length(), roundDrill = length(), rectWidth = length(), rectHeight = length(), rectDrill = length(),
            textHeight = number(TextOutlines.MIN_HEIGHT_MM, TextOutlines.MAX_HEIGHT_MM), trackWidth = length(), holeRadius = length(), boardWidth = length(), boardHeight = length();
    private final LabelFields roundLabel = new LabelFields(), rectLabel = new LabelFields(), trackLabel = new LabelFields();
    private final JCheckBox textMono = new JCheckBox(), textFlip = new JCheckBox();
    private final JComboBox<String> textMill = new JComboBox<>(new String[]{Messages.get("text.mill.outline"), Messages.get("text.mill.inside")});
    private final JLabel error = new JLabel(" ");
    private final Path file;
    private final Consumer<ComponentDefaults> onSaved;

    /** Campi dell'etichetta, uguali per piazzole e tracce. */
    private final class LabelFields {
        final JCheckBox  show = new JCheckBox();
        final JTextField x = offset(), y = offset();

        void addTo(JPanel p) {
            row(p, "prop.showName", show); row(p, "defaults.labelX", x); row(p, "defaults.labelY", y);
        }
        void set(ComponentDefaults.Label l)  { show.setSelected(l.show); put(x, l.offsetXMm); put(y, l.offsetYMm); }
        void read(ComponentDefaults.Label l) { l.show = show.isSelected(); l.offsetXMm = value(x); l.offsetYMm = value(y); }
    }

    public DefaultsDialog(Frame owner, ComponentDefaults current, Path file, Consumer<ComponentDefaults> onSaved) {
        super(owner, Messages.get("defaults.title"), true);
        this.file = file;
        this.onSaved = onSaved;

        JPanel round = section("prop.val.roundPad");
        row(round, "prop.radius", roundRadius); row(round, "defaults.drill", roundDrill); roundLabel.addTo(round);
        JPanel rect = section("prop.val.rectPad");
        row(rect, "prop.widthMm", rectWidth); row(rect, "prop.heightMm", rectHeight); row(rect, "defaults.drill", rectDrill); rectLabel.addTo(rect);
        JPanel track = section("prop.val.track");
        row(track, "prop.thickness", trackWidth); trackLabel.addTo(track);
        JPanel hole = section("prop.val.hole");
        row(hole, "prop.radius", holeRadius);
        JPanel text = section("prop.val.text");
        row(text, "prop.textHeight", textHeight); row(text, "prop.monospaced", textMono); row(text, "defaults.textMill", textMill); row(text, "prop.flipWithBoard", textFlip);
        JPanel board = section("prop.val.boardArea");
        row(board, "prop.widthMm", boardWidth); row(board, "prop.heightMm", boardHeight);
        board.setToolTipText(Messages.get("defaults.boardHint"));

        JPanel columns = new JPanel(new GridLayout(1, 2, 10, 0));
        columns.add(column(round, track, text));
        columns.add(column(rect, hole, board));

        JLabel intro = new JLabel("<html><div style='width:430px'>" + Messages.get("defaults.intro") + " "
                + Messages.get("defaults.boardHint") + "</div></html>");
        intro.setBorder(new EmptyBorder(0, 4, 8, 4));
        error.setForeground(new Color(190, 40, 40));
        error.setBorder(new EmptyBorder(6, 4, 6, 4));

        JButton factory = new JButton(Messages.get("defaults.restore"));
        JButton save    = new JButton(Messages.get("defaults.save"));
        JButton cancel  = new JButton(Messages.get("defaults.cancel"));
        factory.addActionListener(e -> { fill(new ComponentDefaults()); clearError(); });
        save.addActionListener(e -> save());
        cancel.addActionListener(e -> dispose());
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.add(cancel); right.add(save);
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.add(factory, BorderLayout.WEST); buttons.add(right, BorderLayout.EAST);
        JPanel south = new JPanel(new BorderLayout());
        south.add(error, BorderLayout.NORTH); south.add(buttons, BorderLayout.SOUTH);

        JPanel root = new JPanel(new BorderLayout());
        root.setBorder(new EmptyBorder(14, 14, 14, 14));
        root.add(intro, BorderLayout.NORTH); root.add(columns, BorderLayout.CENTER); root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        getRootPane().setDefaultButton(save);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        fill(current);
        pack();
        setResizable(false);
        setLocationRelativeTo(owner);
    }

    // ===== Costruzione =====

    private JTextField length() { return number(ComponentDefaults.MIN_SIZE_MM, ComponentDefaults.MAX_SIZE_MM); }
    private JTextField offset() { return number(-ComponentDefaults.MAX_OFFSET_MM, ComponentDefaults.MAX_OFFSET_MM); }

    /** Campo di testo e non JSpinner: accetta sia la virgola sia il punto, come il pannello proprietà. */
    private JTextField number(double min, double max) {
        JTextField f = new JTextField(7);
        f.setHorizontalAlignment(SwingConstants.RIGHT);
        f.putClientProperty("min", min); f.putClientProperty("max", max);
        numbers.add(f);
        return f;
    }

    private static JPanel section(String titleKey) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder(Messages.get(titleKey)), new EmptyBorder(2, 6, 6, 6)));
        return p;
    }

    private static void row(JPanel p, String labelKey, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = p.getComponentCount() / 2;
        c.anchor = GridBagConstraints.WEST; c.weightx = 1; c.insets = new Insets(3, 2, 3, 12);
        JLabel l = new JLabel(Messages.get(labelKey));
        l.setLabelFor(field);
        p.add(l, c);
        c.gridx = 1; c.weightx = 0; c.insets = new Insets(3, 0, 3, 2);
        p.add(field, c);
    }

    private static JPanel column(JPanel... sections) {
        JPanel p = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
        for (JPanel s : sections) p.add(s, c);
        c.weighty = 1;
        p.add(Box.createGlue(), c);
        return p;
    }

    // ===== Valori =====

    private static void put(JTextField f, double v) {
        f.setText(NumberUtils.floatInvariant(v, 3).replaceAll("0+$", "").replaceAll("\\.$", ""));
    }

    private static double value(JTextField f) { return NumberUtils.parseInvariantFloatDef(f.getText(), Double.NaN); }

    private void fill(ComponentDefaults d) {
        put(roundRadius, d.roundRadiusMm); put(roundDrill, d.roundDrillMm); roundLabel.set(d.roundLabel);
        put(rectWidth, d.rectWidthMm); put(rectHeight, d.rectHeightMm); put(rectDrill, d.rectDrillMm); rectLabel.set(d.rectLabel);
        put(trackWidth, d.trackWidthMm); trackLabel.set(d.trackLabel);
        put(holeRadius, d.holeRadiusMm);
        put(textHeight, d.textHeightMm); textMono.setSelected(d.textMonospaced); textMill.setSelectedIndex(d.textMillInside ? 1 : 0); textFlip.setSelected(d.textFlipWithBoard);
        put(boardWidth, d.boardWidthMm); put(boardHeight, d.boardHeightMm);
    }

    private void clearError() {
        error.setText(" ");
        for (JTextField f : numbers) f.putClientProperty("JComponent.outline", null);
    }

    private void fail(JTextField f, String text) {
        error.setText(text);
        f.putClientProperty("JComponent.outline", "error");
        f.requestFocusInWindow();
        f.selectAll();
    }

    private void save() {
        clearError();
        for (JTextField f : numbers) {
            double min = (Double) f.getClientProperty("min"), max = (Double) f.getClientProperty("max");
            double v = value(f);
            if (!(v >= min && v <= max)) {
                fail(f, Messages.get("defaults.err.range", text(min), text(max)));
                return;
            }
        }
        if (!ComponentDefaults.drillFits(value(roundDrill), value(roundRadius) * 2, value(roundRadius) * 2)) {
            fail(roundDrill, Messages.get("defaults.err.drill")); return;
        }
        if (!ComponentDefaults.drillFits(value(rectDrill), value(rectWidth), value(rectHeight))) {
            fail(rectDrill, Messages.get("defaults.err.drill")); return;
        }
        ComponentDefaults d = new ComponentDefaults();
        d.roundRadiusMm = value(roundRadius); d.roundDrillMm = value(roundDrill); roundLabel.read(d.roundLabel);
        d.rectWidthMm = value(rectWidth); d.rectHeightMm = value(rectHeight); d.rectDrillMm = value(rectDrill); rectLabel.read(d.rectLabel);
        d.trackWidthMm = value(trackWidth); trackLabel.read(d.trackLabel);
        d.holeRadiusMm = value(holeRadius);
        d.textHeightMm = value(textHeight); d.textMonospaced = textMono.isSelected(); d.textMillInside = textMill.getSelectedIndex() == 1; d.textFlipWithBoard = textFlip.isSelected();
        d.boardWidthMm = value(boardWidth); d.boardHeightMm = value(boardHeight);
        try { d.save(file); }
        catch (IOException ex) {
            error.setText(Messages.get("defaults.err.save", String.valueOf(ex.getMessage())));
            return;
        }
        onSaved.accept(d);
        dispose();
    }

    private static String text(double v) { return NumberUtils.floatInvariant(v, 1).replaceAll("\\.0$", ""); }
}
