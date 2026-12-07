/*
   Copyright 2017-2026 e-soul.org
   All rights reserved.

   Redistribution and use in source and binary forms, with or without modification, are permitted
   provided that the following conditions are met:

   1. Redistributions of source code must retain the above copyright notice, this list of conditions
      and the following disclaimer.
   2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions
      and the following disclaimer in the documentation and/or other materials provided with the distribution.

   THIS SOFTWARE IS PROVIDED BY THE AUTHOR AND CONTRIBUTORS ``AS IS'' AND ANY EXPRESS OR IMPLIED
   WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS
   FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE AUTHOR OR CONTRIBUTORS BE LIABLE
   FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING,
   BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR
   BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT
   LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
   SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
*/
package org.esoul.surpass.gui.screenshots;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dialog;
import java.awt.Frame;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.awt.image.MultiResolutionImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Stream;

import javax.imageio.ImageIO;
import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JWindow;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;

import static javax.swing.SwingUtilities.invokeLater;

import org.esoul.surpass.gui.Main;
import org.esoul.surpass.persist.api.PersistenceDefaults;

/**
 * Starts the real Surpass GUI against a temporary copy of a data directory, drives it to every screen shown on the web site and captures each screen as a PNG.
 * The original data directory is never written to. Only public Swing/AWT APIs are used to drive the GUI.
 * <p>
 * Arguments: {@code <output directory> [<source data directory>]}. The source data directory defaults to {@code ~/.surpass}. The master password of the source
 * data is read from the {@value #ENV_VAR_PASSWORD} environment variable or, if not set, prompted for.
 */
public final class ScreenshotTour {

    static final String ENV_VAR_PASSWORD = "SURPASS_SCREENSHOT_PASSWORD";

    static final String SIZES_FILE = "sizes.properties";

    private static final long TIMEOUT_MS = 30_000L;

    private static final long SETTLE_MS = 700L;

    private static final int BACKDROP_MARGIN = 60;

    // Visible main window size in logical pixels; matches the width/height attributes in docs/index.html.
    private static final int WINDOW_WIDTH = 731;

    private static final int WINDOW_HEIGHT = 581;

    private final Path outputDir;

    private final Robot robot = new Robot();

    private final Properties sizes = new Properties();

    private JFrame frame;

    private JWindow backdrop;

    private ScreenshotTour(Path outputDir) throws Exception {
        this.outputDir = outputDir;
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            throw new IllegalArgumentException("Usage: ScreenshotTour <output directory> [<source data directory>]");
        }
        Path outputDir = Path.of(args[0]);
        Path sourceDataDir = args.length > 1 ? Path.of(args[1]) : Path.of(System.getProperty("user.home"), PersistenceDefaults.DEFAULT_DATADIR);
        Path sourceSecrets = sourceDataDir.resolve(PersistenceDefaults.DEFAULT_SECRETS);
        if (!Files.isRegularFile(sourceSecrets)) {
            throw new IllegalStateException("No secrets file found at " + sourceSecrets);
        }

        int status = 0;
        Path tempDataDir = null;
        try {
            Locale.setDefault(Locale.ENGLISH);
            char[] password = readPassword();

            tempDataDir = Files.createTempDirectory("surpass-screenshots-");
            Files.copy(sourceSecrets, tempDataDir.resolve(PersistenceDefaults.DEFAULT_SECRETS));
            System.setProperty(PersistenceDefaults.SYS_PROP_DATADIR, tempDataDir.toString());

            Files.createDirectories(outputDir);
            new ScreenshotTour(outputDir).run(password);
            Arrays.fill(password, '\0');
            System.out.println("Captures written to " + outputDir.toAbsolutePath());
        } catch (Throwable t) {
            t.printStackTrace();
            status = 1;
        } finally {
            deleteRecursively(tempDataDir);
        }
        System.exit(status);
    }

    private static char[] readPassword() throws Exception {
        String fromEnv = System.getenv(ENV_VAR_PASSWORD);
        if (null != fromEnv && !fromEnv.isEmpty()) {
            return fromEnv.toCharArray();
        }
        return invokeAndWait(() -> {
            JPasswordField field = new JPasswordField(24);
            int option = JOptionPane.showConfirmDialog(null, field, "Master password of the demo data", JOptionPane.OK_CANCEL_OPTION,
                    JOptionPane.PLAIN_MESSAGE);
            if (JOptionPane.OK_OPTION == option) {
                char[] password = field.getPassword();
                if (null != password && 0 != password.length) {
                    return password;
                }
            }
            throw new IllegalStateException("No master password provided. Set " + ENV_VAR_PASSWORD + " or enter it when prompted.");
        });
    }

    private void run(char[] password) throws Exception {
        Main.main(new String[0]);
        frame = (JFrame) waitFor("main window", () -> Arrays.stream(Frame.getFrames())
                .filter(f -> f instanceof JFrame && "Surpass".equals(f.getTitle()) && f.isShowing()).findFirst().orElse(null));
        placeWindow();

        JMenu programme = menu("Programme");
        JMenu help = menu("Help");

        // 1. Empty window with the About dialog.
        invokeLater(() -> item(help, "About").doClick());
        JDialog about = waitForDialog("About Surpass");
        capture("gui-empty");
        close(about);

        // 2. Programme menu open with "Load secrets" highlighted.
        JMenuItem load = item(programme, "Load secrets");
        onEdt(() -> MenuSelectionManager.defaultManager()
                .setSelectedPath(new MenuElement[] { frame.getJMenuBar(), programme, programme.getPopupMenu(), load }));
        capture("load-secrets");
        onEdt(() -> MenuSelectionManager.defaultManager().clearSelectedPath());

        // 3. Persistence selection.
        invokeLater(load::doClick);
        JDialog loading = waitForDialog("Loading secrets");
        onEdt(() -> find(loading, JRadioButton.class, r -> "Local File System".equals(r.getText())).setSelected(true));
        capture("select-persistence-local");
        clickAndWaitClosed(loading, button(loading, "OK"));

        // 4. Master password prompt. A placeholder is shown so the screenshot does not reveal the real password length.
        JDialog enterPass = waitForDialog("Enter Master Password");
        JPasswordField passField = find(enterPass, JPasswordField.class, _ -> true);
        onEdt(() -> {
            passField.setText("x".repeat(17));
            passField.requestFocusInWindow();
        });
        capture("enter-master-pass");
        onEdt(() -> passField.setText(new String(password)));
        clickAndWaitClosed(enterPass, button(enterPass, "OK"));

        // 5. Loaded secrets.
        JTable table = find(frame.getContentPane(), JTable.class, _ -> true);
        waitFor("secrets to load", () -> invokeAndWait(() -> table.getRowCount() > 0) ? table : null);
        invokeAndWait(() -> find(frame.getContentPane(), JTextField.class, f -> f.getClass() == JTextField.class).requestFocusInWindow());
        capture("loaded");
        int rowsBeforeAdd = invokeAndWait(table::getRowCount);

        // 6. Change master password. Must happen before adding a secret, because it is refused while unsaved data exists.
        invokeLater(() -> item(programme, "Change master password").doClick());
        JDialog changePass = waitForDialog("Change Master Password");
        onEdt(() -> {
            List<JPasswordField> fields = findAll(changePass, JPasswordField.class);
            int[] lengths = { 17, 19, 19 };
            for (int i = 0; i < fields.size(); i++) {
                fields.get(i).setText("x".repeat(lengths[i % lengths.length]));
            }
            fields.getLast().requestFocusInWindow();
        });
        capture("change-master-password");
        clickAndWaitClosed(changePass, button(changePass, "Cancel"));

        // 7. Add secret.
        JButton addButton = button(frame.getContentPane(), "Add");
        invokeLater(addButton::doClick);
        JDialog addSecret = waitForDialog("Add Secret");
        onEdt(() -> {
            find(addSecret, JTextField.class, f -> f.getClass() == JTextField.class).setText("john.smith@gmail.com");
            JTextArea note = find(addSecret, JTextArea.class, _ -> true);
            note.setText("Amazon account");
            note.requestFocusInWindow();
        });
        capture("add-secret");

        // 8. Secret generation on top of the add dialog.
        invokeLater(button(addSecret, "Generate")::doClick);
        JDialog generate = waitForDialog("Secret Generation");
        onEdt(() -> {
            JButton generateButton = button(generate, "Generate");
            generateButton.doClick();
            generateButton.requestFocusInWindow();
        });
        capture("generate-secret");
        clickAndWaitClosed(generate, button(generate, "OK"));
        clickAndWaitClosed(addSecret, button(addSecret, "Add"));
        waitFor("the new secret to be added", () -> invokeAndWait(() -> table.getRowCount() > rowsBeforeAdd) ? table : null);

        // 9. Exit with unsaved data.
        invokeLater(() -> item(programme, "Exit").doClick());
        JDialog exit = waitForDialog("Exit despite unsaved data?");
        capture("data-loss-protection");
        clickAndWaitClosed(exit, button(exit, "No"));

        try (OutputStream out = Files.newOutputStream(outputDir.resolve(SIZES_FILE))) {
            sizes.store(out, "Logical (unscaled) screenshot sizes, WIDTHxHEIGHT");
        }
    }

    private void placeWindow() throws Exception {
        onEdt(() -> {
            Insets hidden = hiddenBorder();
            frame.setSize(WINDOW_WIDTH + hidden.left + hidden.right, WINDOW_HEIGHT + hidden.top + hidden.bottom);
            frame.setLocationRelativeTo(null);
            Rectangle bounds = frame.getBounds();
            bounds.grow(BACKDROP_MARGIN, BACKDROP_MARGIN);
            // A plain backdrop keeps the area around the window identical in every screenshot. It is briefly made always on top,
            // because Windows does not raise new windows of a background application above the foreground one.
            backdrop = new JWindow();
            backdrop.getContentPane().setBackground(Color.WHITE);
            backdrop.setBounds(bounds);
            backdrop.setAlwaysOnTop(true);
            backdrop.setVisible(true);
        });
        settle();
        // Dropping always-on-top leaves the backdrop above all other applications but below the frame (and the dialogs it owns).
        onEdt(() -> {
            backdrop.setAlwaysOnTop(false);
            frame.setAlwaysOnTop(true);
            frame.toFront();
            frame.requestFocus();
        });
        Rectangle bounds = invokeAndWait(this::visibleBounds);
        // Park the mouse on the backdrop so that nothing is rendered in a hover state.
        robot.mouseMove(bounds.x - BACKDROP_MARGIN / 2, bounds.y - BACKDROP_MARGIN / 2);
        settle();
    }

    /**
     * On Windows the frame bounds include an invisible resize border. The frame insets cover that border plus the visible 1px window border, whose thickness
     * equals the top inset.
     */
    private Insets hiddenBorder() {
        Insets insets = frame.getInsets();
        int border = Math.min(insets.top, Math.min(insets.left, Math.min(insets.right, insets.bottom)));
        return new Insets(insets.top - border, insets.left - border, insets.bottom - border, insets.right - border);
    }

    private Rectangle visibleBounds() {
        Rectangle bounds = frame.getBounds();
        Insets hidden = hiddenBorder();
        return new Rectangle(bounds.x + hidden.left, bounds.y + hidden.top, bounds.width - hidden.left - hidden.right,
                bounds.height - hidden.top - hidden.bottom);
    }

    private void capture(String name) throws Exception {
        settle();
        Rectangle bounds = invokeAndWait(this::visibleBounds);
        BufferedImage onWhite = grab(bounds);
        setBackdrop(Color.BLACK);
        BufferedImage onBlack = grab(bounds);
        setBackdrop(Color.WHITE);
        ImageIO.write(unmatte(onWhite, onBlack), "png", outputDir.resolve(name + ".png").toFile());
        sizes.setProperty(name, bounds.width + "x" + bounds.height);
        System.out.println("Captured " + name);
    }

    private BufferedImage grab(Rectangle bounds) {
        MultiResolutionImage capture = robot.createMultiResolutionScreenCapture(bounds);
        return toBufferedImage(capture.getResolutionVariants().stream().max(Comparator.comparingInt(i -> i.getWidth(null))).orElseThrow());
    }

    private void setBackdrop(Color color) throws Exception {
        onEdt(() -> {
            backdrop.getContentPane().setBackground(color);
            backdrop.repaint();
        });
        settle();
    }

    /**
     * Recovers the transparency around the rounded window corners from two captures over a white and a black backdrop. A pixel with opacity a and colour c
     * shows as a*c + (1-a)*255 on white and a*c on black, so a = 1 - (white - black) / 255 and c = black / a.
     */
    private static BufferedImage unmatte(BufferedImage onWhite, BufferedImage onBlack) {
        int width = onWhite.getWidth();
        int height = onWhite.getHeight();
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int white = onWhite.getRGB(x, y);
                int black = onBlack.getRGB(x, y);
                int diff = 0;
                for (int shift = 0; shift <= 16; shift += 8) {
                    diff = Math.max(diff, ((white >> shift) & 0xFF) - ((black >> shift) & 0xFF));
                }
                int alpha = 255 - Math.clamp(diff, 0, 255);
                int argb = alpha << 24;
                if (alpha > 0) {
                    for (int shift = 0; shift <= 16; shift += 8) {
                        argb |= Math.min(255, ((black >> shift) & 0xFF) * 255 / alpha) << shift;
                    }
                }
                result.setRGB(x, y, argb);
            }
        }
        return result;
    }

    private static BufferedImage toBufferedImage(Image image) {
        if (image instanceof BufferedImage buffered) {
            return buffered;
        }
        BufferedImage buffered = new BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = buffered.createGraphics();
        g.drawImage(image, 0, 0, null);
        g.dispose();
        return buffered;
    }

    private void settle() throws InterruptedException {
        robot.waitForIdle(); // process what the tour just queued
        Thread.sleep(SETTLE_MS); // give things outside Swing's queue time to finish
        robot.waitForIdle(); // process the events that arrived during the sleep
    }

    private JDialog waitForDialog(String title) throws Exception {
        JDialog dialog = waitFor("dialog: " + title, () -> Arrays.stream(Window.getWindows())
                .filter(w -> w instanceof JDialog d && title.equals(d.getTitle()) && d.isShowing()).map(JDialog.class::cast).findFirst().orElse(null));
        settle();
        return dialog;
    }

    private void clickAndWaitClosed(Dialog dialog, AbstractButton button) throws Exception {
        invokeLater(button::doClick);
        waitFor("close dialog via button: " + dialog.getTitle(), () -> invokeAndWait(dialog::isShowing) ? null : dialog);
    }

    private void close(Dialog dialog) throws Exception {
        onEdt(() -> dialog.setVisible(false));
        waitFor("close dialog: " + dialog.getTitle(), () -> invokeAndWait(dialog::isShowing) ? null : dialog);
    }

    private static <T> T waitFor(String what, Callable<T> probe) throws Exception {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            T result = probe.call();
            if (null != result) {
                return result;
            }
            Thread.sleep(100L);
        }
        throw new IllegalStateException("Timed out waiting for " + what);
    }

    private JMenu menu(String text) throws Exception {
        return invokeAndWait(() -> {
            JMenuBar bar = frame.getJMenuBar();
            for (int i = 0; i < bar.getMenuCount(); i++) {
                if (text.equals(bar.getMenu(i).getText())) {
                    return bar.getMenu(i);
                }
            }
            throw new IllegalStateException("No menu " + text);
        });
    }

    private static JMenuItem item(JMenu menu, String text) {
        for (int i = 0; i < menu.getItemCount(); i++) {
            JMenuItem item = menu.getItem(i);
            if (null != item && text.equals(item.getText())) {
                return item;
            }
        }
        throw new IllegalStateException("No menu item " + text + " in " + menu.getText());
    }

    private static JButton button(Container root, String text) {
        return find(root, JButton.class, b -> text.equals(b.getText()));
    }

    private static <T extends Component> T find(Container root, Class<T> type, Predicate<T> predicate) {
        return findAll(root, type).stream().filter(predicate).findFirst()
                .orElseThrow(() -> new IllegalStateException("No matching " + type.getSimpleName() + " in " + root.getName()));
    }

    private static <T extends Component> List<T> findAll(Container root, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) {
                result.add(type.cast(c));
            }
            if (c instanceof Container container) {
                result.addAll(findAll(container, type));
            }
        }
        return result;
    }

    private static void onEdt(Runnable action) throws Exception {
        invokeAndWait(() -> {
            action.run();
            return null;
        });
    }

    /**
     * Run on the Event Dispatcher Thread (EDT).
     */
    private static <T> T invokeAndWait(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> error = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(action.call());
            } catch (Exception e) {
                error.set(e);
            }
        });
        if (null != error.get()) {
            throw error.get();
        }
        return result.get();
    }

    private static void deleteRecursively(Path dir) {
        if (null == dir) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            System.err.println("Could not delete temporary data directory " + dir + ": " + e.getMessage());
        }
    }
}
