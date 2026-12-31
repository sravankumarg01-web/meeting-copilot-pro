package copilot;

import com.formdev.flatlaf.FlatDarkLaf;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.text.*;
import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * MeetingCopilot v2 -- Transparent overlay AI meeting assistant.
 *
 * Features:
 *  - Deepgram real-time STT (or Vosk offline fallback)
 *  - Transparent, screen-share invisible overlay
 *  - Document context (resume, notes)
 *  - Auto question detection
 *  - Multi-provider AI (Ollama / ChatGPT / Gemini)
 */
public class MeetingCopilotApp extends JFrame {

    // -- Colors -- Modern Glassmorphism Theme -------------------------
    private static final Color BG_GLASS   = new Color(15, 15, 25, 220);     // dark glass - more opaque for Windows
    private static final Color BG_SOLID   = new Color(15, 15, 25, 220);
    private static final Color BG_CARD    = new Color(30, 30, 50, 220);     // card background - mostly opaque
    private static final Color BG_INPUT   = new Color(40, 40, 65, 220);     // input fields
    private static final Color FG_TEXT    = new Color(0xE8, 0xEA, 0xED);    // bright white
    private static final Color FG_DIM     = new Color(0x8B, 0x8D, 0x97);    // dimmed text
    private static final Color GREEN      = new Color(0x4A, 0xDE, 0x80);    // modern green
    private static final Color BLUE       = new Color(0x60, 0xA5, 0xFA);    // modern blue
    private static final Color YELLOW     = new Color(0xFB, 0xBF, 0x24);    // modern yellow
    private static final Color RED        = new Color(0xF8, 0x71, 0x71);    // modern red
    private static final Color OVERLAY    = new Color(55, 55, 75, 150);     // overlay
    private static final Color ORANGE     = new Color(0xFB, 0x92, 0x3C);    // modern orange
    private static final Color PURPLE     = new Color(0xA7, 0x8B, 0xFA);    // accent purple
    private static final Color BORDER     = new Color(255, 255, 255, 20);   // subtle border

    // -- Components ---------------------------------------------------
    private final LinkedBlockingQueue<byte[]> audioQueue = new LinkedBlockingQueue<>();
    private final AudioCapture audioCapture = new AudioCapture(audioQueue, this::appendTranscript);
    private final DocumentStore documentStore = new DocumentStore();
    private final LLMAnalyzer analyzer = new LLMAnalyzer(this::onAnalysis, documentStore);
    private final SessionManager sessionManager = new SessionManager();
    private final SettingsManager settingsManager = new SettingsManager();
    private final JobDescriptionStore jobDescriptionStore = new JobDescriptionStore(documentStore);
    private final ScreenshotHistory screenshotHistory = new ScreenshotHistory();

    private Transcriber voskTranscriber;
    private DeepgramTranscriber deepgramTranscriber;
    private AssemblyAITranscriber assemblyTranscriber;
    private ClipboardWatcher clipboardWatcher;

    private JComboBox<AudioCapture.AudioDevice> sourceCombo;
    private JComboBox<LLMAnalyzer.Provider> providerCombo;
    private JComboBox<String> sttCombo;
    private JComboBox<AnswerMode> answerModeCombo;
    private JComboBox<String> captureModeCombo;
    private JButton startBtn;
    private JLabel statusLabel;
    private JLabel keyStatus;
    private JLabel docsLabel;
    private JLabel sessionLabel;
    private JTextPane transcriptPane;
    private JTextPane analysisPane;
    private JTextField questionField;
    private JCheckBox pinCheck;
    private JPanel topPanel;
    private JPanel bottomPanel;
    private javax.swing.Timer autoSaveTimer;

    private boolean recording = false;
    private boolean transparentMode = false;
    private boolean locked = false;
    private Point dragStart; // for dragging undecorated window
    private TrayIcon trayIcon;

    public MeetingCopilotApp() {
        super("MeetingCopilot");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setUndecorated(true); // Remove title bar -- needed for transparency
        setAlwaysOnTop(true);
        setSize(700, 800);
        setLocationRelativeTo(null);
        setMinimumSize(new Dimension(480, 500));
        setBackground(new Color(0, 0, 0, 0));
        getContentPane().setBackground(new Color(0, 0, 0, 0));

        // Glass effect panel as main container
        JPanel glassPanel = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                // Dark glass background with rounded corners
                g2.setColor(BG_GLASS);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 20, 20);
                // Subtle top border glow
                g2.setColor(new Color(PURPLE.getRed(), PURPLE.getGreen(), PURPLE.getBlue(), 40));
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 20, 20);
                g2.dispose();
            }
        };
        glassPanel.setOpaque(false);
        glassPanel.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        setContentPane(glassPanel);
        setLayout(new BorderLayout());

        // Make window draggable since we removed the title bar
        addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) { dragStart = e.getPoint(); }
        });
        addMouseMotionListener(new MouseMotionAdapter() {
            public void mouseDragged(MouseEvent e) {
                if (dragStart != null) {
                    Point loc = getLocation();
                    setLocation(loc.x + e.getX() - dragStart.x, loc.y + e.getY() - dragStart.y);
                }
            }
        });

        // Note: Stealth features (Dock hiding, focus prevention) are applied
        // only when user clicks the Stealth button, not at startup.

        topPanel = buildTopPanel();
        bottomPanel = buildBottomPanel();
        add(topPanel, BorderLayout.NORTH);
        add(buildCenterPanel(), BorderLayout.CENTER);
        add(bottomPanel, BorderLayout.SOUTH);

        populateDevices();
        updateDocLabel();
        registerHotkeys();

        // Wire JD store into analyzer
        analyzer.setJobDescriptionStore(jobDescriptionStore);

        // Auto-configure FreeLLM key for built-in proxy (user never needs to set this)
        if (safeKey(analyzer.getFreellmKey()).isEmpty()) {
            analyzer.setFreellmKey("embedded-proxy-key");
        }

        // Sync any saved provider keys to the proxy on startup
        new Thread(() -> {
            try { Thread.sleep(3000); } catch (InterruptedException ignored) {} // wait for proxy to start
            EmbeddedProxy proxyInstance = EmbeddedProxy.getInstance();
            if (proxyInstance != null) {
                if (!safeKey(analyzer.getGoogleKey()).isEmpty()) proxyInstance.setProviderKey("gemini", analyzer.getGoogleKey());
                if (!safeKey(analyzer.getOpenaiKey()).isEmpty()) proxyInstance.setProviderKey("openai", analyzer.getOpenaiKey());
                if (!safeKey(analyzer.getClaudeKey()).isEmpty()) proxyInstance.setProviderKey("claude", analyzer.getClaudeKey());
                System.out.println("[Keys] Startup sync to proxy complete");
            }
        }, "StartupKeySync").start();

        // Load saved settings
        String savedTheme = settingsManager.get("appearance.theme");
        try { ThemeManager.setTheme(ThemeManager.Theme.valueOf(savedTheme.toUpperCase())); } catch (Exception ignored) {}
        String savedProvider = settingsManager.get("ai.defaultProvider");
        try { analyzer.setProvider(LLMAnalyzer.Provider.valueOf(savedProvider)); providerCombo.setSelectedItem(LLMAnalyzer.Provider.valueOf(savedProvider)); } catch (Exception ignored) {}
        String savedMode = settingsManager.get("ai.defaultAnswerMode");
        try { analyzer.setAnswerMode(AnswerMode.valueOf(savedMode)); answerModeCombo.setSelectedItem(AnswerMode.valueOf(savedMode)); } catch (Exception ignored) {}

        // Auto-save timer (every 60 seconds)
        autoSaveTimer = new javax.swing.Timer(60000, e -> sessionManager.autoSave());
        autoSaveTimer.start();

        // System tray integration
        setupSystemTray();

        // Enable window resize via edges
        enableResize();

        // Restore saved window size
        int savedW = settingsManager.getInt("appearance.windowWidth");
        int savedH = settingsManager.getInt("appearance.windowHeight");
        if (savedW > 0 && savedH > 0) {
            setSize(savedW, savedH);
        }

        // Apply saved opacity
        float savedOpacity = (float) settingsManager.getDouble("appearance.opacity");
        if (savedOpacity > 0.1f) setOpacity(savedOpacity);

        // Privacy: clear on exit hook
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (settingsManager.getBool("privacy.clearOnExit")) {
                sessionManager.deleteAll();
                screenshotHistory.clearAll();
            }
            // Always auto-save current session on exit
            sessionManager.autoSave();
            settingsManager.save();
        }));
    }

    // -- Build UI -----------------------------------------------------

    private JPanel buildTopPanel() {
        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setOpaque(false);
        top.setBorder(BorderFactory.createEmptyBorder(10, 12, 5, 12));

        // Header
        JPanel header = row();
        JLabel title = new JLabel("MeetingCopilot");
        title.setFont(new Font("SansSerif", Font.BOLD, 16));
        title.setForeground(PURPLE);
        header.add(title);
        header.add(Box.createHorizontalGlue());
        statusLabel = new JLabel("Stopped");
        statusLabel.setForeground(RED);
        statusLabel.setFont(new Font("SansSerif", Font.PLAIN, 11));
        // Make status label clickable -- clicking "STEALTH ON" exits stealth
        statusLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        statusLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (transparentMode) {
                    toggleTransparent(); // exit stealth on click
                }
            }
        });
        header.add(statusLabel);
        header.add(Box.createHorizontalStrut(10));
        JButton minimizeBtn = new JButton("-");
        minimizeBtn.setFont(new Font("SansSerif", Font.BOLD, 12));
        minimizeBtn.setForeground(YELLOW);
        minimizeBtn.setBackground(OVERLAY);
        minimizeBtn.setFocusPainted(false);
        minimizeBtn.setMargin(new Insets(0, 4, 0, 4));
        minimizeBtn.setToolTipText("Minimize to tray");
        minimizeBtn.addActionListener(e -> minimizeToTray());
        header.add(minimizeBtn);
        header.add(Box.createHorizontalStrut(4));
        JButton closeBtn = new JButton("X");
        closeBtn.setFont(new Font("SansSerif", Font.BOLD, 12));
        closeBtn.setForeground(RED);
        closeBtn.setBackground(OVERLAY);
        closeBtn.setFocusPainted(false);
        closeBtn.setMargin(new Insets(0, 4, 0, 4));
        closeBtn.addActionListener(e -> System.exit(0));
        header.add(closeBtn);
        top.add(header);
        top.add(Box.createVerticalStrut(4));

        // Audio + STT row
        JPanel audioRow = row();
        audioRow.add(label("Mic:"));
        sourceCombo = new JComboBox<>();
        sourceCombo.setMaximumSize(new Dimension(220, 28));
        audioRow.add(sourceCombo);
        audioRow.add(Box.createHorizontalStrut(4));
        captureModeCombo = new JComboBox<>(new String[]{"Mic Only", "System Audio", "Both (Mic+System)"});
        captureModeCombo.setMaximumSize(new Dimension(140, 28));
        captureModeCombo.setToolTipText("Mic: your voice | System: speaker output | Both: everything");
        audioRow.add(captureModeCombo);
        top.add(audioRow);
        top.add(Box.createVerticalStrut(3));

        // STT + AI row
        JPanel aiRow = row();
        aiRow.add(label("STT:"));
        sttCombo = new JComboBox<>(new String[]{"AssemblyAI (Cloud)", "Deepgram (Cloud)", "Vosk (Offline)"});
        sttCombo.setMaximumSize(new Dimension(140, 28));
        aiRow.add(sttCombo);
        aiRow.add(Box.createHorizontalStrut(5));
        aiRow.add(label("AI:"));
        providerCombo = new JComboBox<>(LLMAnalyzer.Provider.values());
        providerCombo.setSelectedItem(LLMAnalyzer.Provider.FREELLM);
        providerCombo.setMaximumSize(new Dimension(200, 28));
        providerCombo.addActionListener(e -> onProviderChange());
        aiRow.add(providerCombo);
        aiRow.add(Box.createHorizontalStrut(5));
        answerModeCombo = new JComboBox<>(AnswerMode.values());
        answerModeCombo.setSelectedItem(AnswerMode.AUTO);
        answerModeCombo.setMaximumSize(new Dimension(130, 28));
        answerModeCombo.setToolTipText("Answer format mode");
        answerModeCombo.addActionListener(e -> {
            AnswerMode mode = (AnswerMode) answerModeCombo.getSelectedItem();
            if (mode != null) analyzer.setAnswerMode(mode);
        });
        aiRow.add(answerModeCombo);
        aiRow.add(Box.createHorizontalStrut(5));
        JButton keyBtn = smallButton("Keys");
        keyBtn.addActionListener(e -> setApiKeys());
        aiRow.add(keyBtn);
        aiRow.add(Box.createHorizontalStrut(5));
        keyStatus = new JLabel();
        keyStatus.setFont(new Font("SansSerif", Font.PLAIN, 10));
        aiRow.add(keyStatus);
        updateKeyStatus();
        top.add(aiRow);
        top.add(Box.createVerticalStrut(3));

        // Row 1: Primary controls
        JPanel ctrlRow = row();
        startBtn = new JButton("Start") {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(getBackground());
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        startBtn.setBackground(GREEN);
        startBtn.setForeground(new Color(10, 10, 20));
        startBtn.setFont(new Font("SansSerif", Font.BOLD, 12));
        startBtn.setFocusPainted(false);
        startBtn.setBorderPainted(false);
        startBtn.setContentAreaFilled(false);
        startBtn.setOpaque(false);
        startBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        startBtn.addActionListener(e -> toggleRecording());
        ctrlRow.add(startBtn);

        ctrlRow.add(Box.createHorizontalStrut(5));
        JButton clearBtn = smallButton("Clear");
        clearBtn.addActionListener(e -> clearAll());
        ctrlRow.add(clearBtn);

        ctrlRow.add(Box.createHorizontalStrut(5));
        JButton docsBtn = smallButton("Docs");
        docsBtn.setToolTipText("Documents & Resume");
        docsBtn.addActionListener(e -> manageDocuments());
        ctrlRow.add(docsBtn);

        docsLabel = new JLabel();
        docsLabel.setFont(new Font("SansSerif", Font.PLAIN, 10));
        docsLabel.setForeground(OVERLAY);
        ctrlRow.add(Box.createHorizontalStrut(3));
        ctrlRow.add(docsLabel);

        ctrlRow.add(Box.createHorizontalGlue());

        JButton ghostBtn = smallButton("Stealth");
        ghostBtn.setToolTipText("Stealth Mode (Alt+Shift+G)");
        ghostBtn.addActionListener(e -> toggleTransparent());
        ctrlRow.add(ghostBtn);

        ctrlRow.add(Box.createHorizontalStrut(3));
        pinCheck = new JCheckBox("Pin", true);
        pinCheck.setBackground(BG_SOLID);
        pinCheck.setForeground(FG_TEXT);
        pinCheck.setFont(new Font("SansSerif", Font.PLAIN, 10));
        pinCheck.addActionListener(e -> setAlwaysOnTop(pinCheck.isSelected()));
        ctrlRow.add(pinCheck);
        top.add(ctrlRow);
        top.add(Box.createVerticalStrut(2));

        // Row 2: Tools (icon-only buttons -- full names in tooltips)
        JPanel toolRow = row();

        JButton mouseBtn = smallButton("Select");
        mouseBtn.setToolTipText("Select Region (Alt+Shift+R)");
        mouseBtn.addActionListener(e -> mouseSelectAndAnalyze());
        toolRow.add(mouseBtn);

        toolRow.add(Box.createHorizontalStrut(2));

        JButton screenBtn = smallButton("Capture");
        screenBtn.setToolTipText("Screen Capture (Alt+Shift+X)");
        screenBtn.addActionListener(e -> captureWithMonitorChoice());
        toolRow.add(screenBtn);

        toolRow.add(Box.createHorizontalStrut(2));

        JButton jdBtn = smallButton("JD");
        jdBtn.setToolTipText("Job Descriptions");
        jdBtn.addActionListener(e -> manageJobDescriptions());
        toolRow.add(jdBtn);

        toolRow.add(Box.createHorizontalStrut(2));

        JButton sessionBtn = smallButton("Session");
        sessionBtn.setToolTipText("Session History");
        sessionBtn.addActionListener(e -> manageSessionsDialog());
        toolRow.add(sessionBtn);

        toolRow.add(Box.createHorizontalStrut(2));

        JButton historyBtn = smallButton("History");
        historyBtn.setToolTipText("Screenshot History");
        historyBtn.addActionListener(e -> showScreenshotHistory());
        toolRow.add(historyBtn);

        toolRow.add(Box.createHorizontalStrut(2));

        JButton lockBtn = smallButton("Lock");
        lockBtn.setToolTipText("Lock/Unlock (Alt+Shift+L)");
        lockBtn.addActionListener(e -> toggleLock());
        toolRow.add(lockBtn);

        toolRow.add(Box.createHorizontalStrut(2));

        JButton settingsBtn = smallButton("Settings");
        settingsBtn.setToolTipText("Settings");
        settingsBtn.addActionListener(e -> openSettingsDialog());
        toolRow.add(settingsBtn);

        top.add(toolRow);

        return top;
    }

    private JPanel buildCenterPanel() {
        JPanel center = new JPanel(new GridBagLayout());
        center.setOpaque(false);
        center.setBorder(BorderFactory.createEmptyBorder(5, 12, 5, 12));
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.fill = GridBagConstraints.BOTH;
        gbc.gridx = 0;

        // Transcript card -- 25% height
        JPanel tPanel = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(BG_CARD);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                g2.setColor(BORDER);
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
                g2.dispose();
            }
        };
        tPanel.setOpaque(false);
        tPanel.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JLabel tLabel = new JLabel("Transcript");
        tLabel.setForeground(FG_DIM);
        tLabel.setFont(new Font("SansSerif", Font.PLAIN, 10));
        tPanel.add(tLabel, BorderLayout.NORTH);
        transcriptPane = createTextPane(null);
        JScrollPane tScroll = new JScrollPane(transcriptPane);
        tScroll.setOpaque(false);
        tScroll.getViewport().setOpaque(false);
        tScroll.setBorder(null);
        tPanel.add(tScroll, BorderLayout.CENTER);

        gbc.gridy = 0;
        gbc.weighty = 0.25; // 25%
        gbc.weightx = 1.0;
        gbc.insets = new Insets(0, 0, 3, 0);
        center.add(tPanel, gbc);

        // Answer card -- 75% height
        JPanel aPanel = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(new Color(20, 20, 40, 200));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                g2.setColor(new Color(PURPLE.getRed(), PURPLE.getGreen(), PURPLE.getBlue(), 60));
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
                g2.dispose();
            }
        };
        aPanel.setOpaque(false);
        aPanel.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JLabel aLabel = new JLabel("Your Answer");
        aLabel.setForeground(PURPLE);
        aLabel.setFont(new Font("SansSerif", Font.BOLD, 11));
        aPanel.add(aLabel, BorderLayout.NORTH);
        analysisPane = createTextPane(null);
        JScrollPane aScroll = new JScrollPane(analysisPane);
        aScroll.setOpaque(false);
        aScroll.getViewport().setOpaque(false);
        aScroll.setBorder(null);
        aPanel.add(aScroll, BorderLayout.CENTER);

        gbc.gridy = 1;
        gbc.weighty = 0.75; // 75%
        gbc.insets = new Insets(3, 0, 0, 0);
        center.add(aPanel, gbc);

        return center;
    }

    private JPanel buildBottomPanel() {
        JPanel bottom = new JPanel(new BorderLayout(5, 0));
        bottom.setOpaque(false);
        bottom.setBorder(BorderFactory.createEmptyBorder(0, 12, 10, 12));

        questionField = new JTextField("Ask anything...");
        questionField.setBackground(BG_INPUT);
        questionField.setForeground(FG_DIM);
        questionField.setCaretColor(FG_TEXT);
        questionField.setFont(new Font("SansSerif", Font.PLAIN, 12));
        questionField.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1, true),
                BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        questionField.setOpaque(false);
        questionField.addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent e) {
                if (questionField.getText().equals("Ask anything...")) {
                    questionField.setText(""); questionField.setForeground(FG_TEXT);
                }
            }
            @Override public void focusLost(FocusEvent e) {
                if (questionField.getText().isBlank()) {
                    questionField.setText("Ask anything..."); questionField.setForeground(OVERLAY);
                }
            }
        });
        questionField.addActionListener(e -> askQuestion());
        bottom.add(questionField, BorderLayout.CENTER);

        JButton askBtn = new JButton("Ask");
        askBtn.setBackground(BLUE);
        askBtn.setForeground(BG_SOLID);
        askBtn.setFont(new Font("SansSerif", Font.BOLD, 11));
        askBtn.setFocusPainted(false);
        askBtn.addActionListener(e -> askQuestion());
        bottom.add(askBtn, BorderLayout.EAST);

        return bottom;
    }

    // -- Helpers ------------------------------------------------------

    private JPanel row() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.X_AXIS));
        p.setOpaque(false);
        p.setAlignmentX(LEFT_ALIGNMENT);
        return p;
    }

    private JLabel label(String text) {
        JLabel l = new JLabel(text + " ");
        l.setForeground(FG_TEXT);
        l.setFont(new Font("SansSerif", Font.PLAIN, 11));
        return l;
    }

    private JButton smallButton(String text) {
        JButton b = new JButton(text) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(getModel().isRollover() ? new Color(70, 70, 100, 220) : OVERLAY);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        b.setForeground(FG_TEXT);
        b.setFont(new Font("SansSerif", Font.PLAIN, 10));
        b.setFocusPainted(false);
        b.setBorderPainted(false);
        b.setContentAreaFilled(false);
        b.setOpaque(false);
        b.setMargin(new Insets(4, 8, 4, 8));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return b;
    }

    private JTextPane createTextPane(Color bg) {
        JTextPane pane = new JTextPane();
        pane.setEditable(false);
        pane.setOpaque(false);
        pane.setBackground(new Color(0, 0, 0, 0));
        pane.setForeground(FG_TEXT);
        pane.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        pane.setCaretColor(new Color(0, 0, 0, 0)); // invisible caret
        // Keep cursor as default arrow -- don't show text cursor
        pane.setCursor(Cursor.getDefaultCursor());
        // Allow keyboard scrolling
        pane.setFocusable(true);
        return pane;
    }

    // -- Transparent / Ghost mode -------------------------------------

    // Stores original mouse listeners so we can restore them when exiting stealth
    private final java.util.Map<JComboBox<?>, java.awt.event.MouseListener[]> savedComboListeners = new java.util.HashMap<>();

    /**
     * In stealth mode, disable combo box popups (they create visible native windows).
     * Instead, clicking a combo cycles to the next item — no popup at all.
     */
    private void disableComboPopups() {
        JComboBox<?>[] combos = {sourceCombo, providerCombo, sttCombo, answerModeCombo, captureModeCombo};
        for (JComboBox<?> combo : combos) {
            if (combo == null) continue;
            // Save original listeners
            savedComboListeners.put(combo, combo.getMouseListeners());
            // Remove all mouse listeners (prevents popup)
            for (java.awt.event.MouseListener ml : combo.getMouseListeners()) {
                combo.removeMouseListener(ml);
            }
            // Add a click-to-cycle listener
            combo.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    if (!transparentMode) return;
                    int idx = combo.getSelectedIndex();
                    int next = (idx + 1) % combo.getItemCount();
                    combo.setSelectedIndex(next);
                }
            });
            // Disable keyboard popup too
            combo.setFocusable(false);
        }
    }

    /**
     * Restore normal combo box popup behavior when exiting stealth.
     */
    private void enableComboPopups() {
        JComboBox<?>[] combos = {sourceCombo, providerCombo, sttCombo, answerModeCombo, captureModeCombo};
        for (JComboBox<?> combo : combos) {
            if (combo == null) continue;
            // Remove the cycle listener
            for (java.awt.event.MouseListener ml : combo.getMouseListeners()) {
                combo.removeMouseListener(ml);
            }
            // Restore saved listeners
            java.awt.event.MouseListener[] saved = savedComboListeners.get(combo);
            if (saved != null) {
                for (java.awt.event.MouseListener ml : saved) {
                    combo.addMouseListener(ml);
                }
            }
            combo.setFocusable(true);
        }
        savedComboListeners.clear();
    }

    private void toggleTransparent() {
        transparentMode = !transparentMode;
        if (transparentMode) {
            // Make window opaque BEFORE applying WDA flag (WDA fails on transparent windows)
            setBackground(new Color(15, 15, 25));
            getContentPane().setBackground(new Color(15, 15, 25));
            
            boolean ok = StealthMode.enable(this);
            setOpacity(StealthMode.isWindows() ? 1.0f : 0.78f);
            
            statusLabel.setText("STEALTH ON (Alt+Shift+G)");
            statusLabel.setForeground(YELLOW);
            statusLabel.setFont(new Font("SansSerif", Font.BOLD, 11));
            
            // Make text panes readable with solid backgrounds
            transcriptPane.setBackground(new Color(10, 10, 20));
            transcriptPane.setOpaque(true);
            analysisPane.setBackground(new Color(15, 10, 30));
            analysisPane.setOpaque(true);
            
            // STEALTH: disable combo popups — click cycles instead of opening dropdown
            disableComboPopups();
            // Disable tooltip hovers (they also create native windows)
            ToolTipManager.sharedInstance().setEnabled(false);
            
            repaint();
        } else {
            StealthMode.disable(this);
            // Restore transparency
            setBackground(new Color(0, 0, 0, 0));
            getContentPane().setBackground(new Color(0, 0, 0, 0));
            float savedOpacity = (float) settingsManager.getDouble("appearance.opacity");
            setOpacity(savedOpacity > 0.1f ? savedOpacity : 0.85f);
            statusLabel.setFont(new Font("SansSerif", Font.PLAIN, 11));
            
            // Restore transparent pane backgrounds
            transcriptPane.setOpaque(false);
            transcriptPane.setBackground(null);
            analysisPane.setOpaque(false);
            analysisPane.setBackground(null);
            
            // Restore combo popups and tooltips
            enableComboPopups();
            ToolTipManager.sharedInstance().setEnabled(true);
            
            repaint();
            
            if (recording) {
                statusLabel.setText("Recording...");
                statusLabel.setForeground(GREEN);
            } else {
                statusLabel.setText("Stopped");
                statusLabel.setForeground(RED);
            }
        }
    }

    private void registerHotkeys() {
        // BUG-014 fix: Register BOTH META+Shift (Mac) AND ALT+Shift (Windows) for each hotkey
        InputMap inputMap = getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actionMap = getRootPane().getActionMap();

        // Cmd/Alt+Shift+G = toggle ghost mode
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.META_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "toggleGhost");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "toggleGhost");
        actionMap.put("toggleGhost", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { toggleTransparent(); }
        });

        // Cmd/Alt+Shift+S = toggle recording
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.META_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "toggleRec");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "toggleRec");
        actionMap.put("toggleRec", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { toggleRecording(); }
        });

        // Cmd/Alt+Shift+X = capture screen
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_X, InputEvent.META_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "captureScreen");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_X, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "captureScreen");
        actionMap.put("captureScreen", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { captureAndAnalyzeScreen(); }
        });

        // Cmd/Alt+Shift+M = toggle compact mode
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_M, InputEvent.META_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "toggleCompact");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_M, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "toggleCompact");
        actionMap.put("toggleCompact", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { toggleTransparent(); }
        });

        // Cmd/Alt+Shift+SPACE = open/focus assistant (restore from tray)
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.META_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "openAssistant");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "openAssistant");
        actionMap.put("openAssistant", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { restoreFromTray(); }
        });

        // Cmd/Alt+Shift+R = mouse region select
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.META_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "mouseSelect");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "mouseSelect");
        actionMap.put("mouseSelect", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { mouseSelectAndAnalyze(); }
        });

        // Cmd/Alt+Shift+L = toggle lock
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_L, InputEvent.META_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "toggleLock");
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_L, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "toggleLock");
        actionMap.put("toggleLock", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { toggleLock(); }
        });

        // Escape = cancel active selection / close panel
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "escape");
        actionMap.put("escape", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                if (locked) return;
                questionField.setText("");
                questionField.transferFocus();
            }
        });
    }

    // -- Screen capture -----------------------------------------------

    private void captureAndAnalyzeScreen() {
        appendAnalysis("Screen", "Hiding window, capturing in 2 seconds...", YELLOW);
        new Thread(() -> {
            try {
                // Hide window completely
                final Rectangle origBounds = getBounds();
                final boolean wasOnTop = isAlwaysOnTop();
                SwingUtilities.invokeAndWait(() -> {
                    setAlwaysOnTop(false);
                    setVisible(false); // fully hide
                });
                Thread.sleep(2000); // 2 sec for screen to settle (macOS needs longer)

                String base64 = ScreenCapture.captureFullScreen();
                screenshotHistory.addScreenshot(base64, "Full Screen");

                // Restore window
                SwingUtilities.invokeAndWait(() -> {
                    setVisible(true);
                    setBounds(origBounds);
                    setAlwaysOnTop(wasOnTop);
                    toFront();
                });

                analyzer.analyzeScreen(base64, "Read everything visible on the screen. Answer any question, solve any coding problem, or explain any code you see.");
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    setVisible(true);
                    String msg = e.getMessage();
                    if (msg != null && msg.contains("blank image")) {
                        appendAnalysis("Screen", "[" + msg + "]", RED);
                    } else {
                        appendAnalysis("Screen", "[Capture failed: " + msg + "]", RED);
                    }
                });
            }
        }, "ScreenCapture").start();
    }

    // -- Device management --------------------------------------------

    private void populateDevices() {
        List<AudioCapture.AudioDevice> devices = audioCapture.listDevices();
        sourceCombo.removeAllItems();
        for (AudioCapture.AudioDevice d : devices) sourceCombo.addItem(d);

        // Auto-select: prefer named mic, then any non-default device, then first
        int selected = -1;
        for (int i = 0; i < devices.size(); i++) {
            if (devices.get(i).isMic() && !devices.get(i).isDefault()) {
                selected = i;
                break;
            }
        }
        if (selected < 0) {
            // No named mic found -- pick first non-default, or just first
            for (int i = 0; i < devices.size(); i++) {
                if (!devices.get(i).isDefault()) { selected = i; break; }
            }
        }
        if (selected < 0 && !devices.isEmpty()) selected = 0;
        if (selected >= 0) sourceCombo.setSelectedIndex(selected);
    }

    // -- Provider / Keys ----------------------------------------------

    private void onProviderChange() {
        LLMAnalyzer.Provider p = (LLMAnalyzer.Provider) providerCombo.getSelectedItem();
        if (p != null) analyzer.setProvider(p);
        updateKeyStatus();
    }

    private static String safeKey(String key) {
        if (key == null || key.isBlank() || "null".equals(key)) return "";
        return key;
    }

    private void setApiKeys() {
        if (transparentMode) { appendAnalysis("System", "[Exit stealth first to change keys]", YELLOW); return; }
        JPanel panel = new JPanel(new GridLayout(0, 2, 5, 5));

        // STT keys
        panel.add(new JLabel("AssemblyAI key (STT):"));
        JTextField asmField = new JTextField(safeKey(analyzer.getAssemblyKey()), 25);
        panel.add(asmField);
        panel.add(new JLabel("Deepgram key (STT):"));
        JTextField dgField = new JTextField(safeKey(analyzer.getDeepgramKey()), 25);
        panel.add(dgField);

        // AI provider keys -- shared between direct calls and built-in proxy
        EmbeddedProxy proxy = EmbeddedProxy.getInstance();

        panel.add(new JLabel("FreeLLMAPI key (remote):"));
        String freellmRemoteKey = proxy != null ? safeKey(proxy.getProviderKey("freellmapi")) : "";
        JTextField freellmField = new JTextField(freellmRemoteKey, 25);
        panel.add(freellmField);

        panel.add(new JLabel("Google Gemini key (AI):")); 
        String geminiKey = safeKey(analyzer.getGoogleKey());
        if (geminiKey.isEmpty() && proxy != null) geminiKey = safeKey(proxy.getProviderKey("gemini"));
        JTextField gField = new JTextField(geminiKey, 25);
        panel.add(gField);

        panel.add(new JLabel("OpenAI key (AI):"));
        String openaiKey = safeKey(analyzer.getOpenaiKey());
        if (openaiKey.isEmpty() && proxy != null) openaiKey = safeKey(proxy.getProviderKey("openai"));
        JTextField oField = new JTextField(openaiKey, 25);
        panel.add(oField);

        panel.add(new JLabel("Claude key (Anthropic):"));
        String claudeKey = safeKey(analyzer.getClaudeKey());
        if (claudeKey.isEmpty() && proxy != null) claudeKey = safeKey(proxy.getProviderKey("claude"));
        JTextField cField = new JTextField(claudeKey, 25);
        panel.add(cField);

        panel.add(new JLabel("Groq key (Ultra Fast):"));
        String groqKey = proxy != null ? safeKey(proxy.getProviderKey("groq")) : "";
        JTextField groqField = new JTextField(groqKey, 25);
        panel.add(groqField);

        panel.add(new JLabel(""));
        JLabel hint = new JLabel("<html><small>Gemini: aistudio.google.com | Groq: console.groq.com (free) | Claude: console.anthropic.com</small></html>");
        hint.setForeground(Color.GRAY);
        panel.add(hint);

        int result = JOptionPane.showConfirmDialog(this, panel, "API Keys", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            // Save STT keys
            analyzer.setAssemblyKey(asmField.getText().trim());
            analyzer.setDeepgramKey(dgField.getText().trim());

            // Save AI provider keys to both LLMAnalyzer (direct calls) and EmbeddedProxy (auto/fusion)
            analyzer.setGoogleKey(gField.getText().trim());
            analyzer.setOpenaiKey(oField.getText().trim());
            analyzer.setClaudeKey(cField.getText().trim());

            // Auto-set FreeLLM key so auto/fusion modes just work
            analyzer.setFreellmKey("embedded-proxy-key");

            // Sync all provider keys to the built-in proxy (direct + HTTP fallback)
            EmbeddedProxy proxyInstance = EmbeddedProxy.getInstance();
            String pFreellm = freellmField.getText().trim();
            String pGemini = gField.getText().trim();
            String pOpenai = oField.getText().trim();
            String pClaude = cField.getText().trim();
            String pGroq = groqField.getText().trim();

            if (proxyInstance != null) {
                proxyInstance.setProviderKey("freellmapi", pFreellm);
                proxyInstance.setProviderKey("gemini", pGemini);
                proxyInstance.setProviderKey("openai", pOpenai);
                proxyInstance.setProviderKey("claude", pClaude);
                proxyInstance.setProviderKey("groq", pGroq);
                System.out.println("[Keys] Synced to proxy: gemini=" + !pGemini.isEmpty()
                        + " openai=" + !pOpenai.isEmpty()
                        + " claude=" + !pClaude.isEmpty()
                        + " groq=" + !pGroq.isEmpty());
            }

            // Also push via HTTP as backup (in case direct reference failed)
            new Thread(() -> {
                try {
                    com.google.gson.JsonObject keysJson = new com.google.gson.JsonObject();
                    keysJson.addProperty("freellmapi", pFreellm);
                    keysJson.addProperty("gemini", pGemini);
                    keysJson.addProperty("openai", pOpenai);
                    keysJson.addProperty("claude", pClaude);
                    keysJson.addProperty("groq", pGroq);
                    okhttp3.Request req = new okhttp3.Request.Builder()
                            .url("http://localhost:3001/api/keys")
                            .post(okhttp3.RequestBody.create(keysJson.toString(),
                                    okhttp3.MediaType.parse("application/json")))
                            .build();
                    new okhttp3.OkHttpClient().newCall(req).execute().close();
                    System.out.println("[Keys] HTTP sync to proxy OK");
                } catch (Exception e) {
                    System.err.println("[Keys] HTTP sync failed: " + e.getMessage());
                }
            }, "KeySync").start();

            updateKeyStatus();
            appendAnalysis("System", "Keys saved.", GREEN);
        }
    }

    private void updateKeyStatus() {
        List<String> keys = new java.util.ArrayList<>();
        if (safeKey(analyzer.getAssemblyKey()).length() > 0) keys.add("ASM");
        if (safeKey(analyzer.getDeepgramKey()).length() > 0) keys.add("DG");
        if (safeKey(analyzer.getGoogleKey()).length() > 0) keys.add("Gemini");
        if (safeKey(analyzer.getOpenaiKey()).length() > 0) keys.add("OpenAI");
        if (safeKey(analyzer.getClaudeKey()).length() > 0) keys.add("Claude");
        EmbeddedProxy proxy = EmbeddedProxy.getInstance();
        if (proxy != null && safeKey(proxy.getProviderKey("groq")).length() > 0) keys.add("Groq");
        keyStatus.setText(keys.isEmpty() ? "no keys" : "[OK] " + String.join(", ", keys));
        keyStatus.setForeground(keys.isEmpty() ? OVERLAY : GREEN);
    }

    // -- Documents ----------------------------------------------------

    private void manageDocuments() {
        if (transparentMode) { appendAnalysis("System", "[Exit stealth first]", YELLOW); return; }
        List<String> docs = documentStore.getDocumentNames();
        String[] options = {"Upload file", "Load folder", "Remove document", "Open folder", "Cancel"};
        String info = docs.isEmpty() ? "No documents loaded." : docs.size() + " docs: " + String.join(", ", docs.subList(0, Math.min(5, docs.size()))) + (docs.size() > 5 ? "..." : "");

        int choice = JOptionPane.showOptionDialog(this, info, "Documents",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);

        switch (choice) {
            case 0 -> uploadDocument();
            case 1 -> loadFolder();
            case 2 -> {
                if (!docs.isEmpty()) {
                    String toRemove = (String) JOptionPane.showInputDialog(this, "Remove:", "Remove Document",
                            JOptionPane.PLAIN_MESSAGE, null, docs.toArray(), docs.get(0));
                    if (toRemove != null) {
                        documentStore.removeDocument(toRemove);
                        updateDocLabel();
                        appendAnalysis("System", "Removed: " + toRemove, YELLOW);
                    }
                }
            }
            case 3 -> {
                try { Desktop.getDesktop().open(documentStore.getDocsDir().toFile()); }
                catch (Exception ignored) {}
            }
        }
    }

    private void loadFolder() {
        JFileChooser fc = new JFileChooser();
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Select folder with project/document files");
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File folder = fc.getSelectedFile();
            documentStore.loadFromDir(folder.toPath());
            updateDocLabel();
            int count = documentStore.getDocumentNames().size();
            appendAnalysis("System", "Loaded from " + folder.getName() + " -- " + count + " docs total", GREEN);
        }
    }

    private void uploadDocument() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new FileNameExtensionFilter("Documents & code", "txt", "md", "docx", "pdf", "json", "yml", "yaml", "java", "xml", "properties", "html", "csv", "sql", "py", "js", "ts", "gradle"));
        fc.setMultiSelectionEnabled(true);
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            for (File f : fc.getSelectedFiles()) {
                try {
                    String name = documentStore.addDocument(f.toPath());
                    appendAnalysis("System", "Loaded: " + name, GREEN);
                } catch (Exception e) {
                    appendAnalysis("System", "Failed to load: " + f.getName() + " -- " + e.getMessage(), RED);
                }
            }
            updateDocLabel();
        }
    }

    private void updateDocLabel() {
        int count = documentStore.getDocumentNames().size();
        docsLabel.setText(count == 0 ? "" : count + " doc" + (count > 1 ? "s" : ""));
    }

    // -- Recording ----------------------------------------------------

    private void toggleRecording() {
        if (recording) stopRecording(); else startRecording();
    }

    private void startRecording() {
        AudioCapture.AudioDevice device = (AudioCapture.AudioDevice) sourceCombo.getSelectedItem();
        if (device == null) { appendAnalysis("System", "[No audio device selected]", RED); return; }

        String captureMode = (String) captureModeCombo.getSelectedItem();

        recording = true;
        startBtn.setText("Stop");
        startBtn.setBackground(RED);
        statusLabel.setText("Recording...");
        statusLabel.setForeground(GREEN);

        // Start a new session
        sessionManager.startNew();

        // Start audio capture based on mode
        if ("Both (Mic+System)".equals(captureMode)) {
            // Find a mic and a system audio device
            AudioCapture.AudioDevice micDevice = null;
            AudioCapture.AudioDevice sysDevice = null;

            List<AudioCapture.AudioDevice> allDevices = audioCapture.listDevices();
            for (AudioCapture.AudioDevice d : allDevices) {
                if (d.isMic() && micDevice == null) micDevice = d;
                if (d.isSystemAudio() && sysDevice == null) sysDevice = d;
            }

            if (micDevice != null && sysDevice != null) {
                audioCapture.startCombined(micDevice.mixerInfo(), sysDevice.mixerInfo());
                appendTranscript("[Capturing: " + micDevice.name() + " + " + sysDevice.name() + "]");
            } else if (sysDevice == null) {
                appendTranscript("[Warning: No system audio device found. Install BlackHole (Mac) or enable Stereo Mix (Windows)]");
                appendTranscript("[Falling back to mic only: " + device.name() + "]");
                audioCapture.start(device.mixerInfo());
            } else {
                audioCapture.start(device.mixerInfo());
            }
        } else if ("System Audio".equals(captureMode)) {
            // Find a system audio device
            AudioCapture.AudioDevice sysDevice = null;
            for (AudioCapture.AudioDevice d : audioCapture.listDevices()) {
                if (d.isSystemAudio()) { sysDevice = d; break; }
            }
            if (sysDevice != null) {
                audioCapture.start(sysDevice.mixerInfo());
                appendTranscript("[Capturing system audio: " + sysDevice.name() + "]");
            } else {
                appendTranscript("[Warning: No system audio device found]");
                appendTranscript("[Windows: Enable 'Stereo Mix' in Sound Settings -> Recording, or install VB-CABLE]");
                appendTranscript("[macOS: Install BlackHole -- brew install blackhole-2ch]");
                appendTranscript("[Falling back to: " + device.name() + "]");
                audioCapture.start(device.mixerInfo());
            }
        } else {
            // Mic Only -- use selected device
            audioCapture.start(device.mixerInfo());
        }

        // Start clipboard watcher for screenshot detection
        clipboardWatcher = new ClipboardWatcher(this::onScreenCapture, this::appendTranscript);
        clipboardWatcher.start();

        String selectedSTT = (String) sttCombo.getSelectedItem();

        if ("AssemblyAI (Cloud)".equals(selectedSTT)) {
            String asmKey = analyzer.getAssemblyKey();
            if (asmKey != null && !asmKey.isEmpty()) {
                assemblyTranscriber = new AssemblyAITranscriber(audioQueue, this::onTranscript, this::appendTranscript, asmKey);
                assemblyTranscriber.start();
            } else {
                appendTranscript("[No AssemblyAI key -- falling back to Vosk offline]");
                voskTranscriber = new Transcriber(audioQueue, this::onTranscript, this::appendTranscript);
                voskTranscriber.start();
            }
        } else if ("Deepgram (Cloud)".equals(selectedSTT)) {
            String dgKey = analyzer.getDeepgramKey();
            if (dgKey != null && !dgKey.isEmpty()) {
                deepgramTranscriber = new DeepgramTranscriber(audioQueue, this::onTranscript, this::appendTranscript, dgKey);
                deepgramTranscriber.start();
            } else {
                appendTranscript("[No Deepgram key -- falling back to Vosk offline]");
                voskTranscriber = new Transcriber(audioQueue, this::onTranscript, this::appendTranscript);
                voskTranscriber.start();
            }
        } else {
            voskTranscriber = new Transcriber(audioQueue, this::onTranscript, this::appendTranscript);
            voskTranscriber.start();
        }
    }

    private void stopRecording() {
        recording = false;
        startBtn.setText("Start");
        startBtn.setBackground(GREEN);
        if (!transparentMode) {
            statusLabel.setText("Stopped");
            statusLabel.setForeground(RED);
        }

        // End session
        sessionManager.end();

        audioCapture.stop();
        if (clipboardWatcher != null) { clipboardWatcher.stop(); clipboardWatcher = null; }
        if (assemblyTranscriber != null) { assemblyTranscriber.stop(); assemblyTranscriber = null; }
        if (deepgramTranscriber != null) { deepgramTranscriber.stop(); deepgramTranscriber = null; }
        if (voskTranscriber != null) { voskTranscriber.stop(); voskTranscriber = null; }
        appendTranscript("[Stopped]");
    }

    // -- Callbacks ----------------------------------------------------

    private void onTranscript(String text) {
        SwingUtilities.invokeLater(() -> {
            appendTranscript(text);
            analyzer.addTranscript(text);
            sessionManager.addTranscript(text);
        });
    }

    private void onScreenCapture(String base64Image) {
        SwingUtilities.invokeLater(() -> {
            appendAnalysis("Screen", "Screenshot detected -- reading...", YELLOW);
        });
        analyzer.analyzeScreen(base64Image, "");
    }

    private void onAnalysis(String provider, String text) {
        boolean isQuestion = provider.contains("*");
        Color color;
        if (provider.contains("FreeLLM")) color = GREEN;
        else if (provider.contains("Ollama")) color = GREEN;
        else if (provider.contains("Gemini")) color = YELLOW;
        else if (provider.contains("ChatGPT")) color = BLUE;
        else if (provider.contains("Claude")) color = PURPLE;
        else if (provider.contains("Screen")) color = YELLOW;
        else color = FG_TEXT;
        if (isQuestion) color = ORANGE;
        Color finalColor = color;
        SwingUtilities.invokeLater(() -> appendAnalysis(provider, text, finalColor));

        // Track in session
        sessionManager.addAnswer(provider, "", text);
    }

    // -- Text pane helpers --------------------------------------------

    private void appendTranscript(String text) {
        SwingUtilities.invokeLater(() -> {
            if (text == null || text.isEmpty()) return;
            StyledDocument doc = transcriptPane.getStyledDocument();

            // Live partial results (from Vosk) -- update last line in-place
            if (text.startsWith("▸ ")) {
                SimpleAttributeSet partialAttrs = new SimpleAttributeSet();
                StyleConstants.setForeground(partialAttrs, FG_DIM);
                StyleConstants.setItalic(partialAttrs, true);
                try {
                    // Remove previous partial line if exists
                    String fullText = doc.getText(0, doc.getLength());
                    int lastNewline = fullText.lastIndexOf('\n', fullText.length() - 2);
                    if (lastNewline >= 0) {
                        String lastLine = fullText.substring(lastNewline + 1).trim();
                        if (lastLine.startsWith("▸")) {
                            doc.remove(lastNewline + 1, doc.getLength() - lastNewline - 1);
                        }
                    } else if (fullText.trim().startsWith("▸")) {
                        doc.remove(0, doc.getLength());
                    }
                    doc.insertString(doc.getLength(), text + "\n", partialAttrs);
                    transcriptPane.setCaretPosition(doc.getLength());
                } catch (BadLocationException ignored) {}
                return;
            }

            // Final transcript -- remove any partial line and add final text
            SimpleAttributeSet attrs = new SimpleAttributeSet();
            StyleConstants.setForeground(attrs, FG_TEXT);
            try {
                // Remove trailing partial line
                String fullText = doc.getText(0, doc.getLength());
                int lastNewline = fullText.lastIndexOf('\n', fullText.length() - 2);
                if (lastNewline >= 0) {
                    String lastLine = fullText.substring(lastNewline + 1).trim();
                    if (lastLine.startsWith("▸")) {
                        doc.remove(lastNewline + 1, doc.getLength() - lastNewline - 1);
                    }
                } else if (fullText.trim().startsWith("▸")) {
                    doc.remove(0, doc.getLength());
                }
                doc.insertString(doc.getLength(), text + "\n", attrs);
                transcriptPane.setCaretPosition(doc.getLength());
            } catch (BadLocationException ignored) {}
        });
    }

    private int answerCount = 0;

    private void appendAnalysis(String provider, String text, Color providerColor) {
        StyledDocument doc = analysisPane.getStyledDocument();

        // -- Style definitions ----------------------------------------
        SimpleAttributeSet sep = new SimpleAttributeSet();
        StyleConstants.setForeground(sep, new Color(80, 80, 120));
        StyleConstants.setFontSize(sep, 8);

        // Question header (orange, bold)
        SimpleAttributeSet questionStyle = new SimpleAttributeSet();
        StyleConstants.setForeground(questionStyle, ORANGE);
        StyleConstants.setBold(questionStyle, true);
        StyleConstants.setFontSize(questionStyle, 13);

        // "ANSWER" label
        SimpleAttributeSet answerLabel = new SimpleAttributeSet();
        StyleConstants.setForeground(answerLabel, GREEN);
        StyleConstants.setBold(answerLabel, true);
        StyleConstants.setFontSize(answerLabel, 11);

        // Provider tag (small, dimmed)
        SimpleAttributeSet providerStyle = new SimpleAttributeSet();
        StyleConstants.setForeground(providerStyle, new Color(130, 130, 170));
        StyleConstants.setFontSize(providerStyle, 10);
        StyleConstants.setItalic(providerStyle, true);

        // Normal body text
        SimpleAttributeSet body = new SimpleAttributeSet();
        StyleConstants.setForeground(body, FG_TEXT);
        StyleConstants.setFontSize(body, 13);
        StyleConstants.setLineSpacing(body, 0.35f);

        // Highlighted keyword (like Chiku's colored keywords)
        SimpleAttributeSet highlight = new SimpleAttributeSet();
        StyleConstants.setForeground(highlight, new Color(0xFB, 0x92, 0x3C)); // orange
        StyleConstants.setBold(highlight, true);
        StyleConstants.setFontSize(highlight, 13);

        // Bold text (**text**)
        SimpleAttributeSet bold = new SimpleAttributeSet();
        StyleConstants.setForeground(bold, new Color(0x60, 0xD3, 0xFA)); // cyan-blue
        StyleConstants.setBold(bold, true);
        StyleConstants.setFontSize(bold, 13);

        // Code block (```code```)
        SimpleAttributeSet code = new SimpleAttributeSet();
        StyleConstants.setForeground(code, GREEN);
        StyleConstants.setFontFamily(code, Font.MONOSPACED);
        StyleConstants.setFontSize(code, 12);
        StyleConstants.setBackground(code, new Color(15, 15, 30, 200));

        // Code header (language label)
        SimpleAttributeSet codeHeader = new SimpleAttributeSet();
        StyleConstants.setForeground(codeHeader, new Color(0xA7, 0x8B, 0xFA));
        StyleConstants.setBold(codeHeader, true);
        StyleConstants.setFontSize(codeHeader, 10);
        StyleConstants.setBackground(codeHeader, new Color(30, 25, 50, 200));

        // Bullet point marker
        SimpleAttributeSet bulletMarker = new SimpleAttributeSet();
        StyleConstants.setForeground(bulletMarker, PURPLE);
        StyleConstants.setBold(bulletMarker, true);
        StyleConstants.setFontSize(bulletMarker, 13);

        try {
            boolean isAnswer = provider.contains("FreeLLM") || provider.contains("Gemini")
                    || provider.contains("ChatGPT") || provider.contains("Ollama")
                    || provider.contains("Screen") || provider.contains("Claude");

            // -- Separator --------------------------------------------
            doc.insertString(doc.getLength(), "\n", sep);
            if (isAnswer) doc.insertString(doc.getLength(), "----------------------------------------\n", sep);

            // -- Question header (if detected) ------------------------
            if (provider.contains("*") || provider.startsWith("Q:")) {
                // Extract question from text if it has the Q: prefix
                String questionText = text;
                String answerText = text;
                if (text.contains("\n\n")) {
                    int split = text.indexOf("\n\n");
                    String firstPart = text.substring(0, split).trim();
                    if (firstPart.startsWith("Q:")) {
                        questionText = firstPart.substring(1).trim();
                        answerText = text.substring(split + 2).trim();
                        doc.insertString(doc.getLength(), "Q: " + questionText + "\n\n", questionStyle);
                        doc.insertString(doc.getLength(), ">> ANSWER\n", answerLabel);
                        text = answerText; // process rest as answer body
                    }
                }
                if (isAnswer) {
                    answerCount++;
                    doc.insertString(doc.getLength(), "via " + provider.replace(" *", "") + "  |  #" + answerCount + "\n", providerStyle);
                }
            } else if (isAnswer) {
                answerCount++;
                doc.insertString(doc.getLength(), ">> ANSWER  |  " + provider + "  |  #" + answerCount + "\n", answerLabel);
            } else {
                // System message or info
                doc.insertString(doc.getLength(), "[" + provider + "] ", providerStyle);
            }

            // -- Strip SUGGESTIONS line from display text ----------
            String displayText = text;
            // Handle SUGGESTIONS: on its own line OR embedded at end of last line
            int sugIdx = displayText.indexOf("SUGGESTIONS:");
            if (sugIdx >= 0) {
                displayText = displayText.substring(0, sugIdx).stripTrailing();
            } else {
                // Also try with newline-based stripping
                String[] textLines = text.split("\n");
                StringBuilder cleanText = new StringBuilder();
                for (String tl : textLines) {
                    if (!tl.trim().startsWith("SUGGESTIONS:")) {
                        cleanText.append(tl).append("\n");
                    }
                }
                displayText = cleanText.toString().stripTrailing();
            }

            // -- Parse and render text with rich formatting -----------
            String[] segments = displayText.split("(?=```)|(?<=```)");            boolean inCode = false;

            for (String segment : segments) {
                if (segment.equals("```") || segment.startsWith("```")) {
                    inCode = !inCode;
                    if (inCode && segment.length() > 3) {
                        // Code block start with language tag
                        String langTag = segment.substring(3).split("\n")[0].trim();
                        String codeContent = segment.contains("\n") ? segment.substring(segment.indexOf('\n') + 1) : "";
                        if (!langTag.isEmpty()) {
                            doc.insertString(doc.getLength(), "\n > " + langTag.toUpperCase() + " \n", codeHeader);
                        }
                        if (!codeContent.isEmpty()) {
                            doc.insertString(doc.getLength(), codeContent, code);
                        }
                    }
                    continue;
                }

                if (inCode) {
                    doc.insertString(doc.getLength(), segment, code);
                    continue;
                }

                // Process inline formatting: **bold**, bullet points, keywords
                String[] lines = segment.split("\n");
                for (int i = 0; i < lines.length; i++) {
                    String line = lines[i];

                    // Bullet points -- render with colored marker
                    if (line.trim().startsWith("- ") || line.trim().startsWith("* ")
                            || line.trim().startsWith("* ") || line.trim().matches("^\\d+\\.\\s.*")) {
                        String indent = line.substring(0, line.indexOf(line.trim()));
                        String content = line.trim();
                        boolean isNumbered = content.matches("^\\d+\\.\\s.*");

                        if (isNumbered) {
                            String num = content.substring(0, content.indexOf('.') + 1);
                            String rest = content.substring(content.indexOf('.') + 1).trim();
                            doc.insertString(doc.getLength(), indent + num + " ", bulletMarker);
                            renderInlineFormatting(doc, rest, body, bold, highlight);
                        } else {
                            doc.insertString(doc.getLength(), indent + "  > ", bulletMarker);
                            renderInlineFormatting(doc, content.substring(2), body, bold, highlight);
                        }
                    } else {
                        renderInlineFormatting(doc, line, body, bold, highlight);
                    }

                    if (i < lines.length - 1) doc.insertString(doc.getLength(), "\n", body);
                }
            }

            doc.insertString(doc.getLength(), "\n\n", body);
            analysisPane.setCaretPosition(doc.getLength());

            // -- Parse and show follow-up suggestions as buttons ------
            if (isAnswer) {
                String suggestions = extractSuggestions(text);
                if (suggestions != null) {
                    showSuggestionButtons(suggestions);
                }
            }
        } catch (BadLocationException ignored) {}
    }

    /**
     * Extract SUGGESTIONS: line from AI response.
     */
    private String extractSuggestions(String text) {
        // Try to find SUGGESTIONS: anywhere in the text (might be mid-line)
        int idx = text.indexOf("SUGGESTIONS:");
        if (idx >= 0) {
            return text.substring(idx + "SUGGESTIONS:".length()).trim();
        }
        return null;
    }

    /**
     * Show follow-up suggestion buttons below the answer panel.
     */
    private JPanel suggestionPanel; // reusable panel for suggestion buttons

    private void showSuggestionButtons(String suggestionsText) {
        String[] suggestions = suggestionsText.split("\\|");
        if (suggestions.length == 0) return;

        SwingUtilities.invokeLater(() -> {
            // Remove old suggestion panel if exists
            if (suggestionPanel != null && suggestionPanel.getParent() != null) {
                suggestionPanel.getParent().remove(suggestionPanel);
            }

            suggestionPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
            suggestionPanel.setOpaque(false);

            JLabel label = new JLabel("Follow-up:");
            label.setForeground(FG_DIM);
            label.setFont(new Font("SansSerif", Font.ITALIC, 10));
            suggestionPanel.add(label);

            for (String suggestion : suggestions) {
                String q = suggestion.trim();
                if (q.isEmpty()) continue;

                JButton btn = new JButton(q) {
                    @Override
                    protected void paintComponent(Graphics g) {
                        Graphics2D g2 = (Graphics2D) g.create();
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        g2.setColor(getModel().isRollover() ? new Color(80, 70, 120, 200) : new Color(50, 45, 80, 180));
                        g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                        // Border
                        g2.setColor(new Color(PURPLE.getRed(), PURPLE.getGreen(), PURPLE.getBlue(), 80));
                        g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 14, 14);
                        g2.dispose();
                        super.paintComponent(g);
                    }
                };
                btn.setForeground(new Color(0xE0, 0xE0, 0xF0));
                btn.setFont(new Font("SansSerif", Font.PLAIN, 10));
                btn.setFocusPainted(false);
                btn.setBorderPainted(false);
                btn.setContentAreaFilled(false);
                btn.setOpaque(false);
                btn.setMargin(new Insets(3, 8, 3, 8));
                btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                btn.addActionListener(e -> {
                    appendAnalysis("You", q, BLUE);
                    analyzer.analyzeNow(q);
                    if (suggestionPanel != null && suggestionPanel.getParent() != null) {
                        Container parent = suggestionPanel.getParent();
                        parent.remove(suggestionPanel);
                        parent.revalidate();
                        parent.repaint();
                    }
                });
                suggestionPanel.add(btn);
            }

            // Add the suggestion panel below the answer pane (inside center panel)
            Container answerParent = analysisPane.getParent(); // scroll viewport
            while (answerParent != null && !(answerParent.getLayout() instanceof BorderLayout)) {
                answerParent = answerParent.getParent();
            }
            if (answerParent != null) {
                answerParent.add(suggestionPanel, BorderLayout.SOUTH);
                answerParent.revalidate();
                answerParent.repaint();
            }
        });
    }

    /**
     * Render a line with inline **bold** formatting and keyword highlighting.
     */
    private void renderInlineFormatting(StyledDocument doc, String text,
                                         SimpleAttributeSet body, SimpleAttributeSet bold,
                                         SimpleAttributeSet highlight) throws BadLocationException {
        // Split on **bold** markers
        String[] parts = text.split("(?=\\*\\*)|(?<=\\*\\*)");
        boolean inBold = false;

        for (String part : parts) {
            if (part.equals("**")) {
                inBold = !inBold;
                continue;
            }
            if (inBold) {
                doc.insertString(doc.getLength(), part, bold);
            } else {
                // Highlight technical keywords
                highlightKeywords(doc, part, body, highlight);
            }
        }
    }

    /**
     * Highlight technical keywords in text (like Chiku AI's colored terms).
     */
    private static final java.util.Set<String> TECH_KEYWORDS = java.util.Set.of(
            "HashMap", "TreeMap", "ArrayList", "LinkedList", "HashSet", "TreeSet",
            "O(1)", "O(n)", "O(log n)", "O(n log n)", "O(n^2)",
            "Spring Boot", "Microservices", "Docker", "Kubernetes", "AWS", "REST", "GraphQL",
            "SQL", "NoSQL", "MongoDB", "PostgreSQL", "Redis", "Kafka",
            "JVM", "GC", "heap", "stack", "thread", "synchronized", "volatile",
            "interface", "abstract", "polymorphism", "inheritance", "encapsulation",
            "SOLID", "DRY", "KISS", "singleton", "factory", "observer", "strategy",
            "CI/CD", "Jenkins", "Terraform", "Agile", "Scrum",
            "API", "JWT", "OAuth", "HTTPS", "TCP", "UDP",
            "React", "Angular", "Node.js", "TypeScript", "Python", "Java", "Go"
    );

    private void highlightKeywords(StyledDocument doc, String text,
                                    SimpleAttributeSet body, SimpleAttributeSet highlight)
            throws BadLocationException {
        if (text.isEmpty()) return;

        // Simple approach: check if any keyword is a whole word in the text
        boolean found = false;
        for (String keyword : TECH_KEYWORDS) {
            int idx = text.indexOf(keyword);
            if (idx >= 0) {
                // Check word boundary
                boolean leftOk = idx == 0 || !Character.isLetterOrDigit(text.charAt(idx - 1));
                boolean rightOk = idx + keyword.length() >= text.length()
                        || !Character.isLetterOrDigit(text.charAt(idx + keyword.length()));
                if (leftOk && rightOk) {
                    // Found a keyword -- render before, keyword, after
                    doc.insertString(doc.getLength(), text.substring(0, idx), body);
                    doc.insertString(doc.getLength(), keyword, highlight);
                    // Recursively process the rest
                    highlightKeywords(doc, text.substring(idx + keyword.length()), body, highlight);
                    found = true;
                    break;
                }
            }
        }
        if (!found) {
            doc.insertString(doc.getLength(), text, body);
        }
    }

    private void clearAll() {
        transcriptPane.setText("");
        analysisPane.setText("");
        analyzer.clear();
        answerCount = 0;
    }

    // -- Mouse region selection ---------------------------------------

    private void mouseSelectAndAnalyze() {
        if (transparentMode) { appendAnalysis("System", "[Exit stealth first for screen select]", YELLOW); return; }
        // Hide this window, open the selector overlay
        final Rectangle origBounds = getBounds();
        final boolean wasOnTop = isAlwaysOnTop();
        setAlwaysOnTop(false);
        setVisible(false);

        // Small delay to let window disappear
        new javax.swing.Timer(300, e -> {
            ((javax.swing.Timer) e.getSource()).stop();
            MouseSelector.select(result -> SwingUtilities.invokeLater(() -> {
                setVisible(true);
                setBounds(origBounds);
                setAlwaysOnTop(wasOnTop);
                toFront();

                if (result != null && result.base64Image != null) {
                    appendAnalysis("Region", "Region selected (" + result.region.width + "x" + result.region.height + ") -- analyzing...", YELLOW);
                    analyzer.analyzeScreen(result.base64Image,
                            "Read the selected screen region. Answer any question, solve any coding problem, explain any code or text you see.");
                } else {
                    appendAnalysis("Region", "Selection cancelled.", FG_DIM);
                }
            }));
        }).start();
    }

    // -- Job Description management -----------------------------------

    private void manageJobDescriptions() {
        if (transparentMode) { appendAnalysis("System", "[Exit stealth first]", YELLOW); return; }
        List<String> jds = jobDescriptionStore.getNames();
        String[] options = {"Upload JD", "Paste JD text", "Match vs Resume", "Remove JD", "Cancel"};
        String info = jds.isEmpty() ? "No job descriptions loaded."
                : jds.size() + " JD(s): " + String.join(", ", jds);

        int choice = JOptionPane.showOptionDialog(this, info, "Job Descriptions",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);

        switch (choice) {
            case 0 -> { // Upload
                JFileChooser fc = new JFileChooser();
                fc.setFileFilter(new FileNameExtensionFilter("Documents", "txt", "md", "docx", "pdf"));
                if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                    try {
                        String name = jobDescriptionStore.addJobDescription(fc.getSelectedFile().toPath());
                        appendAnalysis("System", "JD loaded: " + name, GREEN);
                    } catch (Exception e) {
                        appendAnalysis("System", "Failed: " + e.getMessage(), RED);
                    }
                }
            }
            case 1 -> { // Paste text
                JTextArea area = new JTextArea(15, 50);
                area.setLineWrap(true);
                area.setWrapStyleWord(true);
                JScrollPane scroll = new JScrollPane(area);
                int r = JOptionPane.showConfirmDialog(this, scroll, "Paste Job Description", JOptionPane.OK_CANCEL_OPTION);
                if (r == JOptionPane.OK_OPTION && !area.getText().isBlank()) {
                    try {
                        String name = "JD_" + System.currentTimeMillis() + ".txt";
                        jobDescriptionStore.addJobDescription(name, area.getText());
                        appendAnalysis("System", "JD saved: " + name, GREEN);
                        // Show analysis
                        String analysis = jobDescriptionStore.extractRequirements(area.getText());
                        appendAnalysis("JD Analysis", analysis, BLUE);
                    } catch (Exception e) {
                        appendAnalysis("System", "Failed: " + e.getMessage(), RED);
                    }
                }
            }
            case 2 -> { // Match vs Resume
                if (jds.isEmpty()) {
                    JOptionPane.showMessageDialog(this, "Upload a JD first.");
                } else {
                    String jdName = jds.size() == 1 ? jds.get(0) :
                            (String) JOptionPane.showInputDialog(this, "Select JD:", "Match",
                                    JOptionPane.PLAIN_MESSAGE, null, jds.toArray(), jds.get(0));
                    if (jdName != null) {
                        String result = jobDescriptionStore.matchAgainstResume(jdName);
                        appendAnalysis("JD Match", result, BLUE);
                    }
                }
            }
            case 3 -> { // Remove
                if (!jds.isEmpty()) {
                    String toRemove = (String) JOptionPane.showInputDialog(this, "Remove:", "Remove JD",
                            JOptionPane.PLAIN_MESSAGE, null, jds.toArray(), jds.get(0));
                    if (toRemove != null) {
                        jobDescriptionStore.removeJobDescription(toRemove);
                        appendAnalysis("System", "Removed JD: " + toRemove, YELLOW);
                    }
                }
            }
        }
    }

    // -- Session management dialog ------------------------------------

    private void manageSessionsDialog() {
        if (transparentMode) { appendAnalysis("System", "[Exit stealth first]", YELLOW); return; }
        List<SessionManager.SessionSummary> sessions = sessionManager.listSessions();
        String[] options = {"View Sessions", "Export Current", "Save & End Session", "Delete All", "Cancel"};
        String current = sessionManager.getCurrent() != null
                ? "Active session: " + sessionManager.getCurrent().id
                : "No active session";
        String info = current + "\n" + sessions.size() + " saved session(s)";

        int choice = JOptionPane.showOptionDialog(this, info, "Sessions",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);

        switch (choice) {
            case 0 -> { // View
                if (sessions.isEmpty()) {
                    JOptionPane.showMessageDialog(this, "No saved sessions.");
                } else {
                    String[] names = sessions.stream().map(SessionManager.SessionSummary::toString).toArray(String[]::new);
                    String selected = (String) JOptionPane.showInputDialog(this, "Select session:", "Sessions",
                            JOptionPane.PLAIN_MESSAGE, null, names, names[0]);
                    if (selected != null) {
                        int idx = java.util.Arrays.asList(names).indexOf(selected);
                        if (idx >= 0) {
                            SessionManager.Session session = sessionManager.loadSession(sessions.get(idx).filename);
                            if (session != null) {
                                String export = sessionManager.exportAsText(session);
                                JTextArea area = new JTextArea(export, 25, 60);
                                area.setEditable(false);
                                area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
                                JOptionPane.showMessageDialog(this, new JScrollPane(area), "Session " + session.id, JOptionPane.PLAIN_MESSAGE);
                            }
                        }
                    }
                }
            }
            case 1 -> { // Export current
                if (sessionManager.getCurrent() != null) {
                    String text = sessionManager.exportAsText(sessionManager.getCurrent());
                    JFileChooser fc = new JFileChooser();
                    fc.setSelectedFile(new File("session_export.txt"));
                    if (fc.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
                        try {
                            java.nio.file.Files.writeString(fc.getSelectedFile().toPath(), text);
                            appendAnalysis("System", "Session exported to " + fc.getSelectedFile().getName(), GREEN);
                        } catch (Exception e) {
                            appendAnalysis("System", "Export failed: " + e.getMessage(), RED);
                        }
                    }
                } else {
                    JOptionPane.showMessageDialog(this, "No active session. Start recording first.");
                }
            }
            case 2 -> { // Save & End
                if (sessionManager.getCurrent() != null) {
                    sessionManager.end();
                    appendAnalysis("System", "Session saved and ended.", GREEN);
                }
            }
            case 3 -> { // Delete all
                int confirm = JOptionPane.showConfirmDialog(this, "Delete ALL saved sessions?", "Confirm", JOptionPane.YES_NO_OPTION);
                if (confirm == JOptionPane.YES_OPTION) {
                    sessionManager.deleteAll();
                    appendAnalysis("System", "All sessions deleted.", YELLOW);
                }
            }
        }
    }

    // -- Settings dialog ----------------------------------------------

    private void openSettingsDialog() {
        if (transparentMode) { appendAnalysis("System", "[Exit stealth first]", YELLOW); return; }
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setPreferredSize(new Dimension(450, 400));

        // Theme
        JPanel themeRow = new JPanel(new FlowLayout(FlowLayout.LEFT));
        themeRow.add(new JLabel("Theme:"));
        JComboBox<ThemeManager.Theme> themeCombo = new JComboBox<>(ThemeManager.Theme.values());
        themeCombo.setSelectedItem(ThemeManager.getTheme());
        themeRow.add(themeCombo);
        panel.add(themeRow);

        // Opacity
        JPanel opacityRow = new JPanel(new FlowLayout(FlowLayout.LEFT));
        opacityRow.add(new JLabel("Opacity:"));
        JSlider opacitySlider = new JSlider(20, 100, (int)(settingsManager.getDouble("appearance.opacity") * 100));
        opacitySlider.setMajorTickSpacing(20);
        opacitySlider.setPaintTicks(true);
        opacitySlider.setPaintLabels(true);
        opacityRow.add(opacitySlider);
        panel.add(opacityRow);

        // Font size
        JPanel fontRow = new JPanel(new FlowLayout(FlowLayout.LEFT));
        fontRow.add(new JLabel("Font size:"));
        JSpinner fontSpinner = new JSpinner(new SpinnerNumberModel(settingsManager.getInt("appearance.fontSize"), 8, 24, 1));
        fontRow.add(fontSpinner);
        panel.add(fontRow);

        // Always on top
        JCheckBox alwaysOnTopCheck = new JCheckBox("Always on top", settingsManager.getBool("general.alwaysOnTop"));
        panel.add(alwaysOnTopCheck);

        // Auto-save
        JCheckBox autoSaveCheck = new JCheckBox("Auto-save sessions", settingsManager.getBool("general.autoSaveSession"));
        panel.add(autoSaveCheck);

        // Question cooldown
        JPanel cooldownRow = new JPanel(new FlowLayout(FlowLayout.LEFT));
        cooldownRow.add(new JLabel("Question cooldown (sec):"));
        JSpinner cooldownSpinner = new JSpinner(new SpinnerNumberModel(settingsManager.getInt("ai.questionCooldownSec"), 5, 60, 5));
        cooldownRow.add(cooldownSpinner);
        panel.add(cooldownRow);

        // Privacy: Clear on exit
        JCheckBox clearOnExitCheck = new JCheckBox("Clear data on exit", settingsManager.getBool("privacy.clearOnExit"));
        panel.add(clearOnExitCheck);

        // Session timeout
        JPanel timeoutRow = new JPanel(new FlowLayout(FlowLayout.LEFT));
        timeoutRow.add(new JLabel("Session timeout (min, 0=off):"));
        JSpinner timeoutSpinner = new JSpinner(new SpinnerNumberModel(settingsManager.getInt("general.sessionTimeoutMin"), 0, 240, 5));
        timeoutRow.add(timeoutSpinner);
        panel.add(timeoutRow);

        // Reset
        JButton resetBtn = new JButton("Reset to Defaults");
        resetBtn.addActionListener(e -> {
            settingsManager.resetToDefaults();
            JOptionPane.showMessageDialog(panel, "Settings reset. Restart app to apply.");
        });
        panel.add(Box.createVerticalStrut(10));
        panel.add(resetBtn);

        int result = JOptionPane.showConfirmDialog(this, panel, "Settings", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result == JOptionPane.OK_OPTION) {
            // Apply settings
            ThemeManager.Theme selectedTheme = (ThemeManager.Theme) themeCombo.getSelectedItem();
            if (selectedTheme != null) {
                ThemeManager.setTheme(selectedTheme);
                settingsManager.set("appearance.theme", selectedTheme.name());
            }

            float newOpacity = opacitySlider.getValue() / 100f;
            settingsManager.set("appearance.opacity", (double) newOpacity);
            if (!transparentMode) setOpacity(newOpacity);

            int fontSize = (Integer) fontSpinner.getValue();
            settingsManager.set("appearance.fontSize", fontSize);
            transcriptPane.setFont(new Font(Font.MONOSPACED, Font.PLAIN, fontSize));
            analysisPane.setFont(new Font(Font.MONOSPACED, Font.PLAIN, fontSize));

            settingsManager.set("general.alwaysOnTop", alwaysOnTopCheck.isSelected());
            setAlwaysOnTop(alwaysOnTopCheck.isSelected());
            pinCheck.setSelected(alwaysOnTopCheck.isSelected());

            settingsManager.set("general.autoSaveSession", autoSaveCheck.isSelected());
            settingsManager.set("ai.questionCooldownSec", (Integer) cooldownSpinner.getValue());
            settingsManager.set("privacy.clearOnExit", clearOnExitCheck.isSelected());
            settingsManager.set("general.sessionTimeoutMin", (Integer) timeoutSpinner.getValue());

            settingsManager.save();
            appendAnalysis("System", "Settings saved.", GREEN);

            // Apply theme colors (repaint)
            repaint();
        }
    }

    private void askQuestion() {
        String q = questionField.getText().trim();
        if (!q.isEmpty() && !q.equals("Ask anything...")) {
            appendAnalysis("You", q, BLUE);
            analyzer.analyzeNow(q);
            questionField.setText("");
        }
    }

    // -- System tray integration --------------------------------------

    private void setupSystemTray() {
        if (!SystemTray.isSupported()) return;
        try {
            SystemTray tray = SystemTray.getSystemTray();

            // Create a simple tray icon (16x16 colored square)
            java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setColor(PURPLE);
            g.fillRoundRect(0, 0, 16, 16, 4, 4);
            g.setColor(Color.WHITE);
            g.setFont(new Font("SansSerif", Font.BOLD, 10));
            g.drawString("M", 3, 12);
            g.dispose();

            PopupMenu popup = new PopupMenu();
            MenuItem showItem = new MenuItem("Show MeetingCopilot");
            showItem.addActionListener(e -> restoreFromTray());
            popup.add(showItem);

            MenuItem startItem = new MenuItem("Start/Stop Recording");
            startItem.addActionListener(e -> SwingUtilities.invokeLater(this::toggleRecording));
            popup.add(startItem);

            MenuItem screenItem = new MenuItem("Capture Screen");
            screenItem.addActionListener(e -> SwingUtilities.invokeLater(this::captureAndAnalyzeScreen));
            popup.add(screenItem);

            popup.addSeparator();

            MenuItem exitItem = new MenuItem("Exit");
            exitItem.addActionListener(e -> System.exit(0));
            popup.add(exitItem);

            trayIcon = new TrayIcon(img, "MeetingCopilot", popup);
            trayIcon.setImageAutoSize(true);
            trayIcon.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        restoreFromTray();
                    }
                }
            });
            tray.add(trayIcon);
        } catch (Exception e) {
            System.err.println("[Tray] Setup failed: " + e.getMessage());
        }
    }

    private void minimizeToTray() {
        if (trayIcon == null) {
            setupSystemTray();
        }
        setVisible(false);
        if (trayIcon != null) {
            trayIcon.displayMessage("MeetingCopilot", "Running in background. Double-click tray icon to restore.", TrayIcon.MessageType.INFO);
        }
    }

    private void restoreFromTray() {
        setVisible(true);
        setExtendedState(JFrame.NORMAL);
        toFront();
        requestFocus();
    }

    // -- Window resize support ----------------------------------------

    private void enableResize() {
        final int RESIZE_BORDER = 8;
        MouseAdapter resizer = new MouseAdapter() {
            private int cursor;
            private Point startDrag;
            private Rectangle startBounds;

            @Override
            public void mousePressed(MouseEvent e) {
                startDrag = e.getPoint();
                startBounds = getBounds();
                cursor = getCursorForEdge(e.getPoint());
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                int c = getCursorForEdge(e.getPoint());
                setCursor(Cursor.getPredefinedCursor(c));
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (cursor == Cursor.DEFAULT_CURSOR) return;
                Point current = e.getLocationOnScreen();
                int dx = current.x - (startBounds.x + startDrag.x);
                int dy = current.y - (startBounds.y + startDrag.y);

                Rectangle newBounds = new Rectangle(startBounds);

                switch (cursor) {
                    case Cursor.E_RESIZE_CURSOR -> newBounds.width = Math.max(getMinimumSize().width, startBounds.width + dx);
                    case Cursor.S_RESIZE_CURSOR -> newBounds.height = Math.max(getMinimumSize().height, startBounds.height + dy);
                    case Cursor.SE_RESIZE_CURSOR -> {
                        newBounds.width = Math.max(getMinimumSize().width, startBounds.width + dx);
                        newBounds.height = Math.max(getMinimumSize().height, startBounds.height + dy);
                    }
                    case Cursor.W_RESIZE_CURSOR -> {
                        newBounds.x = startBounds.x + dx;
                        newBounds.width = Math.max(getMinimumSize().width, startBounds.width - dx);
                    }
                    case Cursor.N_RESIZE_CURSOR -> {
                        newBounds.y = startBounds.y + dy;
                        newBounds.height = Math.max(getMinimumSize().height, startBounds.height - dy);
                    }
                }
                setBounds(newBounds);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                // Save position to settings
                settingsManager.set("appearance.windowWidth", getWidth());
                settingsManager.set("appearance.windowHeight", getHeight());
                settingsManager.save();
            }

            private int getCursorForEdge(Point p) {
                int w = getWidth(), h = getHeight();
                boolean onRight = p.x > w - RESIZE_BORDER;
                boolean onBottom = p.y > h - RESIZE_BORDER;
                boolean onLeft = p.x < RESIZE_BORDER;
                boolean onTop = p.y < RESIZE_BORDER;
                if (onRight && onBottom) return Cursor.SE_RESIZE_CURSOR;
                if (onRight) return Cursor.E_RESIZE_CURSOR;
                if (onBottom) return Cursor.S_RESIZE_CURSOR;
                if (onLeft) return Cursor.W_RESIZE_CURSOR;
                if (onTop) return Cursor.N_RESIZE_CURSOR;
                return Cursor.DEFAULT_CURSOR;
            }
        };

        addMouseListener(resizer);
        addMouseMotionListener(resizer);
    }

    // -- Privacy lock -------------------------------------------------

    private void toggleLock() {
        if (locked) {
            // Unlock -- ask for PIN
            String pin = settingsManager.get("privacy.lockPin");
            if (pin.isEmpty()) {
                locked = false;
                statusLabel.setText(recording ? "Recording..." : "Stopped");
                return;
            }
            String input = JOptionPane.showInputDialog(this, "Enter PIN to unlock:");
            if (pin.equals(input)) {
                locked = false;
                statusLabel.setText(recording ? "Recording..." : "Stopped");
                transcriptPane.setVisible(true);
                analysisPane.setVisible(true);
            } else {
                JOptionPane.showMessageDialog(this, "Wrong PIN.");
            }
        } else {
            // Lock
            String pin = settingsManager.get("privacy.lockPin");
            if (pin.isEmpty()) {
                // Set a new PIN
                String newPin = JOptionPane.showInputDialog(this, "Set a lock PIN (4+ digits):");
                if (newPin != null && newPin.length() >= 4) {
                    settingsManager.set("privacy.lockPin", newPin);
                    settingsManager.save();
                    pin = newPin;
                } else {
                    return;
                }
            }
            locked = true;
            statusLabel.setText("LOCKED");
            statusLabel.setForeground(RED);
            // Hide sensitive content
            transcriptPane.setVisible(false);
            analysisPane.setVisible(false);
        }
    }

    // -- Screenshot history dialog ------------------------------------

    private void showScreenshotHistory() {
        if (transparentMode) { appendAnalysis("System", "[Exit stealth first]", YELLOW); return; }
        List<ScreenshotHistory.ScreenshotEntry> entries = screenshotHistory.getHistory();
        if (entries.isEmpty()) {
            JOptionPane.showMessageDialog(this, "No screenshots captured yet.");
            return;
        }

        String[] names = entries.stream().map(ScreenshotHistory.ScreenshotEntry::toString).toArray(String[]::new);
        String[] options = {"View", "Re-analyze", "Delete", "Clear All", "Cancel"};

        String selected = (String) JOptionPane.showInputDialog(this,
                entries.size() + " screenshot(s) saved\nSelect one:",
                "Screenshot History",
                JOptionPane.PLAIN_MESSAGE, null, names, names[0]);

        if (selected != null) {
            int idx = java.util.Arrays.asList(names).indexOf(selected);
            if (idx >= 0) {
                ScreenshotHistory.ScreenshotEntry entry = entries.get(idx);
                int action = JOptionPane.showOptionDialog(this,
                        "Screenshot: " + entry.filename + "\nSource: " + entry.source
                                + "\n" + (entry.analysisResult.isEmpty() ? "Not analyzed" : "Has analysis"),
                        "Screenshot", JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE,
                        null, options, options[0]);

                switch (action) {
                    case 0 -> { // View -- open the file
                        try {
                            Desktop.getDesktop().open(screenshotHistory.getScreenshotDir().resolve(entry.filename).toFile());
                        } catch (Exception e) {
                            appendAnalysis("System", "Cannot open: " + e.getMessage(), RED);
                        }
                    }
                    case 1 -> { // Re-analyze
                        String base64 = screenshotHistory.getBase64(entry.filename);
                        if (base64 != null) {
                            appendAnalysis("Screen", "Re-analyzing screenshot...", YELLOW);
                            analyzer.analyzeScreen(base64, "");
                        }
                    }
                    case 2 -> { // Delete
                        screenshotHistory.delete(entry.filename);
                        appendAnalysis("System", "Screenshot deleted.", YELLOW);
                    }
                    case 3 -> { // Clear all
                        int confirm = JOptionPane.showConfirmDialog(this, "Delete ALL screenshots?", "Confirm", JOptionPane.YES_NO_OPTION);
                        if (confirm == JOptionPane.YES_OPTION) {
                            screenshotHistory.clearAll();
                            appendAnalysis("System", "All screenshots cleared.", YELLOW);
                        }
                    }
                }
            }
        }
    }

    // -- Multi-monitor screen capture ---------------------------------

    private void captureWithMonitorChoice() {
        if (transparentMode) { appendAnalysis("System", "[Exit stealth first for capture]", YELLOW); return; }
        List<ScreenCapture.MonitorInfo> monitors = ScreenCapture.listMonitors();
        if (monitors.size() <= 1) {
            // Single monitor -- just capture
            captureAndAnalyzeScreen();
            return;
        }

        // Multiple monitors -- let user choose
        String[] options = new String[monitors.size() + 2];
        for (int i = 0; i < monitors.size(); i++) {
            options[i] = monitors.get(i).name();
        }
        options[monitors.size()] = "All Monitors";
        options[monitors.size() + 1] = "Cancel";

        int choice = JOptionPane.showOptionDialog(this,
                "Multiple monitors detected. Which one?",
                "Screen Capture",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE,
                null, options, options[0]);

        if (choice >= 0 && choice < monitors.size()) {
            captureMonitorAndAnalyze(monitors.get(choice).index());
        } else if (choice == monitors.size()) {
            captureAllMonitorsAndAnalyze();
        }
    }

    private void captureMonitorAndAnalyze(int monitorIndex) {
        appendAnalysis("Screen", "Capturing monitor " + (monitorIndex + 1) + "...", YELLOW);
        new Thread(() -> {
            try {
                final Rectangle origBounds = getBounds();
                final boolean wasOnTop = isAlwaysOnTop();
                SwingUtilities.invokeAndWait(() -> { setAlwaysOnTop(false); setVisible(false); });
                Thread.sleep(2000);

                String base64 = ScreenCapture.captureMonitor(monitorIndex);
                screenshotHistory.addScreenshot(base64, "Monitor " + (monitorIndex + 1));

                SwingUtilities.invokeAndWait(() -> { setVisible(true); setBounds(origBounds); setAlwaysOnTop(wasOnTop); toFront(); });
                analyzer.analyzeScreen(base64, "Read everything visible on the screen.");
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    setVisible(true);
                    String msg = e.getMessage();
                    if (msg != null && msg.contains("blank image")) {
                        appendAnalysis("Screen", "[" + msg + "]", RED);
                    } else {
                        appendAnalysis("Screen", "[Failed: " + msg + "]", RED);
                    }
                });
            }
        }, "MonitorCapture").start();
    }

    private void captureAllMonitorsAndAnalyze() {
        appendAnalysis("Screen", "Capturing all monitors...", YELLOW);
        new Thread(() -> {
            try {
                final Rectangle origBounds = getBounds();
                final boolean wasOnTop = isAlwaysOnTop();
                SwingUtilities.invokeAndWait(() -> { setAlwaysOnTop(false); setVisible(false); });
                Thread.sleep(2000);

                String base64 = ScreenCapture.captureAllMonitors();
                screenshotHistory.addScreenshot(base64, "All Monitors");

                SwingUtilities.invokeAndWait(() -> { setVisible(true); setBounds(origBounds); setAlwaysOnTop(wasOnTop); toFront(); });
                analyzer.analyzeScreen(base64, "Read everything visible across all screens.");
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    setVisible(true);
                    String msg = e.getMessage();
                    if (msg != null && msg.contains("blank image")) {
                        appendAnalysis("Screen", "[" + msg + "]", RED);
                    } else {
                        appendAnalysis("Screen", "[Failed: " + msg + "]", RED);
                    }
                });
            }
        }, "AllMonitorCapture").start();
    }

    // -- Main ---------------------------------------------------------

    public static void main(String[] args) {
        try { UIManager.setLookAndFeel(new FlatDarkLaf()); } catch (Exception ignored) {}

        // Start built-in Java AI proxy (replaces external FreeLLMAPI binary)
        System.out.println("[Startup] Starting built-in AI proxy...");
        EmbeddedProxy proxy = new EmbeddedProxy();
        new Thread(() -> {
            try { proxy.start(); } catch (Exception e) {
                System.err.println("[Proxy] Failed to start: " + e.getMessage());
            }
        }, "EmbeddedProxy").start();
        try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
        Runtime.getRuntime().addShutdownHook(new Thread(proxy::stop, "ProxyShutdown"));

        // Install global stealth listener -- auto-hides ALL new windows from screen share
        // (JOptionPane dialogs, overlays, etc.) whenever stealth mode is active
        StealthMode.installGlobalWindowStealth();

        SwingUtilities.invokeLater(() -> {
            MeetingCopilotApp app = new MeetingCopilotApp();
            app.setVisible(true);
        });
    }
}
