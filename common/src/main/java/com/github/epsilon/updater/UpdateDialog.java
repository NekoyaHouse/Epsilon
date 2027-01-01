package com.github.epsilon.updater;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

class UpdateDialog extends JFrame {

    enum Outcome {
        CONTINUE_LAUNCH,
        EXIT_FOR_RESTART
    }

    private static final String CARD_PROMPT = "prompt";
    private static final String CARD_DOWNLOADING = "downloading";
    private static final String CARD_COMPLETED = "completed";
    private static final String CARD_ERROR = "error";

    private static final Color BG_WINDOW = new Color(0x11, 0x13, 0x19);
    private static final Color BG_CARD = new Color(0x18, 0x1B, 0x24);
    private static final Color BG_ELEVATED = new Color(0x20, 0x25, 0x33);
    private static final Color BORDER_SUBTLE = new Color(0x2A, 0x30, 0x40);
    private static final Color TEXT_PRIMARY = new Color(0xF3, 0xF5, 0xFA);
    private static final Color TEXT_SECONDARY = new Color(0x9A, 0xA3, 0xB8);
    private static final Color TEXT_MUTED = new Color(0x6C, 0x74, 0x8A);
    private static final Color ACCENT = new Color(0x6D, 0x7C, 0xFF);
    private static final Color ACCENT_HOVER = new Color(0x80, 0x8E, 0xFF);
    private static final Color ACCENT_PRESSED = new Color(0x59, 0x68, 0xEB);
    private static final Color ACCENT_END = new Color(0x9B, 0x7B, 0xFF);
    private static final Color ACCENT_SOFT = new Color(0x6D, 0x7C, 0xFF, 0x2B);
    private static final Color SUCCESS = new Color(0x34, 0xD3, 0x99);
    private static final Color SUCCESS_SOFT = new Color(0x34, 0xD3, 0x99, 0x28);
    private static final Color DANGER = new Color(0xF8, 0x71, 0x71);
    private static final Color DANGER_SOFT = new Color(0xF8, 0x71, 0x71, 0x28);

    private static final int WINDOW_WIDTH = 520;
    private static final int WINDOW_HEIGHT = 430;
    private static final int CORNER_RADIUS = 18;

    private final UpdateInfo updateInfo;
    private final UpdaterEnvironment env;
    private final UpdaterConfig config;
    private final UpdateInstaller installer;
    private final UpdaterStrings strings;
    private final Font baseFont;
    private final CountDownLatch closeLatch = new CountDownLatch(1);

    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cardContainer = new JPanel(cardLayout);

    private JCheckBox skipVersionCheckBox;
    private JLabel progressStageLabel;
    private JLabel progressPercentLabel;
    private JLabel progressDetailLabel;
    private SmoothProgressBar progressBar;
    private JLabel completedFileLabel;
    private JLabel completedDeferredLabel;
    private JTextArea errorMessageArea;
    private CloseButton headerCloseButton;

    private volatile boolean downloading = false;
    private AtomicBoolean cancelFlag = new AtomicBoolean(false);
    private Outcome outcome = Outcome.CONTINUE_LAUNCH;
    private UpdateInstaller.InstallResult installResult = null;

    UpdateDialog(
            UpdateInfo updateInfo,
            UpdaterEnvironment env,
            UpdaterConfig config,
            UpdateInstaller installer,
            UpdaterStrings strings
    ) {
        super(strings.windowTitle());
        this.updateInfo = updateInfo;
        this.env = env;
        this.config = config;
        this.installer = installer;
        this.strings = strings;
        this.baseFont = resolveUiFont();

        setTitle(strings.windowTitle());
        setResizable(false);
        setAlwaysOnTop(true);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);

        List<Image> icons = loadIcons();
        if (!icons.isEmpty()) {
            setIconImages(icons);
        }

        setUndecorated(true);
        setBackground(BG_WINDOW);

        boolean shapeSupported = checkShapeSupport();
        RoundedRootPanel root = new RoundedRootPanel(shapeSupported ? CORNER_RADIUS : 0);
        root.setLayout(new BorderLayout());
        root.setPreferredSize(new Dimension(WINDOW_WIDTH, WINDOW_HEIGHT));

        root.add(buildHeader(icons.isEmpty() ? null : icons.get(icons.size() - 1)), BorderLayout.NORTH);

        cardContainer.setOpaque(false);
        cardContainer.add(buildPromptCard(), CARD_PROMPT);
        cardContainer.add(buildDownloadingCard(), CARD_DOWNLOADING);
        cardContainer.add(buildCompletedCard(), CARD_COMPLETED);
        cardContainer.add(buildErrorCard(), CARD_ERROR);
        root.add(cardContainer, BorderLayout.CENTER);

        setContentPane(root);
        pack();
        if (shapeSupported) {
            try {
                setShape(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), CORNER_RADIUS, CORNER_RADIUS));
            } catch (Throwable ignored) {
            }
        }
        setLocationRelativeTo(null);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                handleWindowClose();
            }

            @Override
            public void windowClosed(WindowEvent e) {
                closeLatch.countDown();
            }
        });

        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "epsilon-close");
        getRootPane().getActionMap().put("epsilon-close", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                handleWindowClose();
            }
        });
    }

    void awaitClose() throws InterruptedException {
        closeLatch.await();
    }

    @Override
    public void dispose() {
        try {
            super.dispose();
        } finally {
            closeLatch.countDown();
        }
    }

    Outcome getOutcome() {
        return outcome;
    }

    UpdateInstaller.InstallResult getInstallResult() {
        return installResult;
    }

    private JPanel buildHeader(Image iconImage) {
        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        header.setBorder(new EmptyBorder(18, 22, 12, 18));

        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.X_AXIS));

        JComponent iconBadge = new IconBadge(iconImage);
        left.add(iconBadge);
        left.add(Box.createHorizontalStrut(11));

        JPanel titleStack = new JPanel();
        titleStack.setOpaque(false);
        titleStack.setLayout(new BoxLayout(titleStack, BoxLayout.Y_AXIS));

        JLabel title = new JLabel(strings.windowTitle());
        title.setFont(baseFont.deriveFont(Font.BOLD, 15f));
        title.setForeground(TEXT_PRIMARY);

        JLabel meta = new JLabel(env.loaderDisplayName() + "  ·  Minecraft " + env.minecraftVersion());
        meta.setFont(baseFont.deriveFont(Font.PLAIN, 11.5f));
        meta.setForeground(TEXT_MUTED);

        titleStack.add(title);
        titleStack.add(Box.createVerticalStrut(2));
        titleStack.add(meta);
        left.add(titleStack);

        header.add(left, BorderLayout.WEST);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        right.add(new VersionTransitionPill(env.currentVersion(), updateInfo.displayVersion(), baseFont));

        headerCloseButton = new CloseButton();
        headerCloseButton.addActionListener(e -> handleWindowClose());
        right.add(headerCloseButton);

        header.add(right, BorderLayout.EAST);

        installWindowDrag(header);
        return header;
    }

    private JPanel buildPromptCard() {
        JPanel panel = new JPanel(new BorderLayout(0, 12));
        panel.setOpaque(false);
        panel.setBorder(new EmptyBorder(4, 22, 20, 22));

        JPanel headline = new JPanel();
        headline.setOpaque(false);
        headline.setLayout(new BoxLayout(headline, BoxLayout.Y_AXIS));

        JLabel title = new JLabel(strings.availableTitle());
        title.setFont(baseFont.deriveFont(Font.BOLD, 19f));
        title.setForeground(TEXT_PRIMARY);
        title.setAlignmentX(LEFT_ALIGNMENT);

        StringBuilder metaLine = new StringBuilder(strings.availableSubtitle(env.loaderDisplayName(), env.minecraftVersion()));
        String sizeText = updateInfo.assetSize() > 0 ? UpdaterStrings.formatBytes(updateInfo.assetSize()) : strings.unknownSize();
        metaLine.append("  ·  ").append(sizeText);
        String shortDate = formatPublishedDate(updateInfo.publishedAt());
        if (!shortDate.isEmpty()) {
            metaLine.append("  ·  ").append(shortDate);
        }

        JLabel subtitle = new JLabel(metaLine.toString());
        subtitle.setFont(baseFont.deriveFont(Font.PLAIN, 12.5f));
        subtitle.setForeground(TEXT_SECONDARY);
        subtitle.setAlignmentX(LEFT_ALIGNMENT);

        headline.add(title);
        headline.add(Box.createVerticalStrut(4));
        headline.add(subtitle);
        panel.add(headline, BorderLayout.NORTH);

        RoundedCard notesCard = new RoundedCard(BG_CARD, BORDER_SUBTLE, 12);
        notesCard.setLayout(new BorderLayout(0, 6));
        notesCard.setBorder(new EmptyBorder(12, 14, 12, 10));

        JPanel notesHeader = new JPanel(new BorderLayout());
        notesHeader.setOpaque(false);

        JLabel notesTitle = new JLabel(strings.releaseNotesHeader());
        notesTitle.setFont(baseFont.deriveFont(Font.BOLD, 12f));
        notesTitle.setForeground(TEXT_SECONDARY);
        notesHeader.add(notesTitle, BorderLayout.WEST);

        ActionButton releasePageLink = new ActionButton(strings.viewReleasePage(), ActionButton.Style.LINK, baseFont);
        releasePageLink.addActionListener(e -> openInBrowser(updateInfo.htmlUrl()));
        notesHeader.add(releasePageLink, BorderLayout.EAST);

        notesCard.add(notesHeader, BorderLayout.NORTH);

        JTextArea notesArea = new JTextArea(formatReleaseNotes(updateInfo.releaseNotes(), strings.emptyReleaseNotes()));
        notesArea.setEditable(false);
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        notesArea.setOpaque(false);
        notesArea.setForeground(TEXT_PRIMARY);
        notesArea.setFont(baseFont.deriveFont(Font.PLAIN, 12.5f));
        notesArea.setCaretPosition(0);
        notesArea.setBorder(new EmptyBorder(2, 0, 2, 6));

        JScrollPane scrollPane = new JScrollPane(notesArea);
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.getVerticalScrollBar().setUI(new DarkScrollBarUI());
        scrollPane.getVerticalScrollBar().setPreferredSize(new Dimension(7, Integer.MAX_VALUE));
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);

        notesCard.add(scrollPane, BorderLayout.CENTER);
        panel.add(notesCard, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(12, 0));
        footer.setOpaque(false);
        footer.setBorder(new EmptyBorder(4, 0, 0, 0));

        skipVersionCheckBox = new JCheckBox(strings.skipThisVersion());
        skipVersionCheckBox.setOpaque(false);
        skipVersionCheckBox.setFocusPainted(false);
        skipVersionCheckBox.setFont(baseFont.deriveFont(Font.PLAIN, 12f));
        skipVersionCheckBox.setForeground(TEXT_MUTED);
        skipVersionCheckBox.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        footer.add(skipVersionCheckBox, BorderLayout.WEST);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        buttons.setOpaque(false);

        ActionButton laterBtn = new ActionButton(strings.laterButton(), ActionButton.Style.SECONDARY, baseFont);
        laterBtn.addActionListener(e -> {
            if (skipVersionCheckBox.isSelected() && config != null) {
                config.setSkippedVersion(updateInfo.displayVersion());
            }
            outcome = Outcome.CONTINUE_LAUNCH;
            dispose();
        });

        ActionButton updateBtn = new ActionButton(strings.updateNowButton(), ActionButton.Style.PRIMARY, baseFont);
        updateBtn.addActionListener(e -> startDownload());

        buttons.add(laterBtn);
        buttons.add(updateBtn);
        footer.add(buttons, BorderLayout.EAST);

        panel.add(footer, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildDownloadingCard() {
        JPanel panel = new JPanel(new BorderLayout(0, 16));
        panel.setOpaque(false);
        panel.setBorder(new EmptyBorder(12, 22, 20, 22));

        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));

        center.add(Box.createVerticalGlue());

        RoundedCard card = new RoundedCard(BG_CARD, BORDER_SUBTLE, 14);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(24, 22, 24, 22));

        JLabel title = new JLabel(strings.updatingTitle());
        title.setFont(baseFont.deriveFont(Font.BOLD, 17f));
        title.setForeground(TEXT_PRIMARY);
        title.setAlignmentX(LEFT_ALIGNMENT);

        progressStageLabel = new JLabel(strings.stageDownloading(updateInfo.assetName()));
        progressStageLabel.setFont(baseFont.deriveFont(Font.PLAIN, 12.5f));
        progressStageLabel.setForeground(TEXT_SECONDARY);
        progressStageLabel.setAlignmentX(LEFT_ALIGNMENT);

        progressBar = new SmoothProgressBar();
        progressBar.setAlignmentX(LEFT_ALIGNMENT);
        progressBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 10));
        progressBar.setPreferredSize(new Dimension(420, 10));

        JPanel statsRow = new JPanel(new BorderLayout());
        statsRow.setOpaque(false);
        statsRow.setAlignmentX(LEFT_ALIGNMENT);
        statsRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));

        progressDetailLabel = new JLabel(" ");
        progressDetailLabel.setFont(baseFont.deriveFont(Font.PLAIN, 12f));
        progressDetailLabel.setForeground(TEXT_MUTED);

        progressPercentLabel = new JLabel("0%");
        progressPercentLabel.setFont(baseFont.deriveFont(Font.BOLD, 12.5f));
        progressPercentLabel.setForeground(ACCENT_HOVER);

        statsRow.add(progressDetailLabel, BorderLayout.WEST);
        statsRow.add(progressPercentLabel, BorderLayout.EAST);

        card.add(title);
        card.add(Box.createVerticalStrut(6));
        card.add(progressStageLabel);
        card.add(Box.createVerticalStrut(20));
        card.add(progressBar);
        card.add(Box.createVerticalStrut(10));
        card.add(statsRow);

        center.add(card);
        center.add(Box.createVerticalGlue());
        panel.add(center, BorderLayout.CENTER);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        footer.setOpaque(false);

        ActionButton cancelBtn = new ActionButton(strings.cancelButton(), ActionButton.Style.SECONDARY, baseFont);
        cancelBtn.addActionListener(e -> cancelFlag.set(true));
        footer.add(cancelBtn);
        panel.add(footer, BorderLayout.SOUTH);

        return panel;
    }

    private JPanel buildCompletedCard() {
        JPanel panel = new JPanel(new BorderLayout(0, 16));
        panel.setOpaque(false);
        panel.setBorder(new EmptyBorder(10, 22, 20, 22));

        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));
        center.add(Box.createVerticalGlue());

        StatusCircleIcon checkIcon = new StatusCircleIcon(true);
        checkIcon.setAlignmentX(CENTER_ALIGNMENT);
        center.add(checkIcon);
        center.add(Box.createVerticalStrut(16));

        JLabel title = new JLabel(strings.completedTitle(), SwingConstants.CENTER);
        title.setFont(baseFont.deriveFont(Font.BOLD, 19f));
        title.setForeground(TEXT_PRIMARY);
        title.setAlignmentX(CENTER_ALIGNMENT);
        center.add(title);
        center.add(Box.createVerticalStrut(8));

        JLabel subtitle = new JLabel(
                "<html><div style='text-align:center;width:390px;'>"
                        + escapeHtml(strings.completedSubtitle(updateInfo.displayVersion()))
                        + "</div></html>",
                SwingConstants.CENTER
        );
        subtitle.setFont(baseFont.deriveFont(Font.PLAIN, 13f));
        subtitle.setForeground(TEXT_SECONDARY);
        subtitle.setAlignmentX(CENTER_ALIGNMENT);
        center.add(subtitle);
        center.add(Box.createVerticalStrut(16));

        RoundedCard fileCard = new RoundedCard(BG_CARD, BORDER_SUBTLE, 10);
        fileCard.setLayout(new BoxLayout(fileCard, BoxLayout.Y_AXIS));
        fileCard.setBorder(new EmptyBorder(10, 14, 10, 14));
        fileCard.setAlignmentX(CENTER_ALIGNMENT);

        completedFileLabel = new JLabel(strings.installedFileLabel(updateInfo.assetName()));
        completedFileLabel.setFont(baseFont.deriveFont(Font.PLAIN, 12f));
        completedFileLabel.setForeground(TEXT_PRIMARY);
        completedFileLabel.setAlignmentX(CENTER_ALIGNMENT);
        fileCard.add(completedFileLabel);

        completedDeferredLabel = new JLabel(strings.oldJarDeferredNote());
        completedDeferredLabel.setFont(baseFont.deriveFont(Font.PLAIN, 11.5f));
        completedDeferredLabel.setForeground(TEXT_MUTED);
        completedDeferredLabel.setAlignmentX(CENTER_ALIGNMENT);
        completedDeferredLabel.setVisible(false);
        fileCard.add(Box.createVerticalStrut(4));
        fileCard.add(completedDeferredLabel);

        center.add(fileCard);
        center.add(Box.createVerticalGlue());
        panel.add(center, BorderLayout.CENTER);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        footer.setOpaque(false);

        ActionButton continueBtn = new ActionButton(strings.continueAnywayButton(), ActionButton.Style.SECONDARY, baseFont);
        continueBtn.addActionListener(e -> {
            outcome = Outcome.CONTINUE_LAUNCH;
            dispose();
        });

        ActionButton restartBtn = new ActionButton(strings.exitToRestartButton(), ActionButton.Style.PRIMARY, baseFont);
        restartBtn.addActionListener(e -> {
            outcome = Outcome.EXIT_FOR_RESTART;
            dispose();
        });

        footer.add(continueBtn);
        footer.add(restartBtn);
        panel.add(footer, BorderLayout.SOUTH);

        return panel;
    }

    private JPanel buildErrorCard() {
        JPanel panel = new JPanel(new BorderLayout(0, 14));
        panel.setOpaque(false);
        panel.setBorder(new EmptyBorder(10, 22, 20, 22));

        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));
        center.add(Box.createVerticalGlue());

        StatusCircleIcon errIcon = new StatusCircleIcon(false);
        errIcon.setAlignmentX(CENTER_ALIGNMENT);
        center.add(errIcon);
        center.add(Box.createVerticalStrut(14));

        JLabel title = new JLabel(strings.errorTitle(), SwingConstants.CENTER);
        title.setFont(baseFont.deriveFont(Font.BOLD, 18f));
        title.setForeground(TEXT_PRIMARY);
        title.setAlignmentX(CENTER_ALIGNMENT);
        center.add(title);
        center.add(Box.createVerticalStrut(6));

        JLabel subtitle = new JLabel(strings.errorSubtitle(), SwingConstants.CENTER);
        subtitle.setFont(baseFont.deriveFont(Font.PLAIN, 12.5f));
        subtitle.setForeground(TEXT_SECONDARY);
        subtitle.setAlignmentX(CENTER_ALIGNMENT);
        center.add(subtitle);
        center.add(Box.createVerticalStrut(14));

        RoundedCard detailCard = new RoundedCard(BG_CARD, BORDER_SUBTLE, 10);
        detailCard.setLayout(new BorderLayout());
        detailCard.setBorder(new EmptyBorder(10, 12, 10, 12));
        detailCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, 96));

        errorMessageArea = new JTextArea();
        errorMessageArea.setEditable(false);
        errorMessageArea.setLineWrap(true);
        errorMessageArea.setWrapStyleWord(true);
        errorMessageArea.setOpaque(false);
        errorMessageArea.setForeground(DANGER);
        errorMessageArea.setFont(baseFont.deriveFont(Font.PLAIN, 12f));
        detailCard.add(errorMessageArea, BorderLayout.CENTER);
        center.add(detailCard);

        center.add(Box.createVerticalGlue());
        panel.add(center, BorderLayout.CENTER);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        footer.setOpaque(false);

        ActionButton browserBtn = new ActionButton(strings.openInBrowserButton(), ActionButton.Style.SECONDARY, baseFont);
        browserBtn.addActionListener(e -> openInBrowser(updateInfo.htmlUrl()));

        ActionButton continueBtn = new ActionButton(strings.continueLaunchButton(), ActionButton.Style.SECONDARY, baseFont);
        continueBtn.addActionListener(e -> {
            outcome = Outcome.CONTINUE_LAUNCH;
            dispose();
        });

        ActionButton retryBtn = new ActionButton(strings.retryButton(), ActionButton.Style.PRIMARY, baseFont);
        retryBtn.addActionListener(e -> startDownload());

        footer.add(browserBtn);
        footer.add(continueBtn);
        footer.add(retryBtn);
        panel.add(footer, BorderLayout.SOUTH);

        return panel;
    }

    private void startDownload() {
        downloading = true;
        cancelFlag = new AtomicBoolean(false);
        headerCloseButton.setEnabled(false);

        progressStageLabel.setText(strings.stageDownloading(updateInfo.assetName()));
        progressDetailLabel.setText(" ");
        progressPercentLabel.setText("0%");
        progressBar.setIndeterminate(true);
        progressBar.setProgress(0.0);
        cardLayout.show(cardContainer, CARD_DOWNLOADING);

        Thread worker = new Thread(() -> {
            try {
                UpdateInstaller.InstallResult result = installer.downloadAndInstall(
                        updateInfo,
                        env,
                        config,
                        this::onDownloadProgress,
                        cancelFlag
                );
                SwingUtilities.invokeLater(() -> {
                    downloading = false;
                    headerCloseButton.setEnabled(true);
                    installResult = result;
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(1.0);
                    completedFileLabel.setText(strings.installedFileLabel(result.installedJar().getFileName().toString()));
                    completedDeferredLabel.setVisible(result.hasDeferredFileOps());
                    cardLayout.show(cardContainer, CARD_COMPLETED);
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    downloading = false;
                    headerCloseButton.setEnabled(true);
                    progressBar.setIndeterminate(false);
                    String msg = cancelFlag.get()
                            ? strings.cancelledMessage()
                            : (ex.getMessage() == null || ex.getMessage().isBlank() ? ex.getClass().getSimpleName() : ex.getMessage());
                    errorMessageArea.setText(msg);
                    cardLayout.show(cardContainer, CARD_ERROR);
                });
            }
        }, "Epsilon-Updater-Download");
        worker.setDaemon(true);
        worker.start();
    }

    private void onDownloadProgress(UpdateInstaller.Stage stage, long downloaded, long total, double bytesPerSec) {
        SwingUtilities.invokeLater(() -> {
            switch (stage) {
                case DOWNLOADING -> {
                    progressStageLabel.setText(strings.stageDownloading(updateInfo.assetName()));
                    if (total > 0) {
                        double ratio = Math.min(1.0, Math.max(0.0, (double) downloaded / total));
                        progressBar.setIndeterminate(false);
                        progressBar.setProgress(ratio);
                        progressPercentLabel.setText((int) Math.round(ratio * 100.0) + "%");
                        String speed = UpdaterStrings.formatSpeed(bytesPerSec);
                        String detail = UpdaterStrings.formatBytes(downloaded) + " / " + UpdaterStrings.formatBytes(total);
                        progressDetailLabel.setText(speed.isEmpty() ? detail : detail + "  ·  " + speed);
                    } else {
                        progressBar.setIndeterminate(true);
                        progressPercentLabel.setText("...");
                        String speed = UpdaterStrings.formatSpeed(bytesPerSec);
                        String detail = UpdaterStrings.formatBytes(downloaded);
                        progressDetailLabel.setText(speed.isEmpty() ? detail : detail + "  ·  " + speed);
                    }
                }
                case VERIFYING -> {
                    progressStageLabel.setText(strings.stageVerifying());
                    progressBar.setIndeterminate(true);
                    progressPercentLabel.setText("100%");
                }
                case INSTALLING -> {
                    progressStageLabel.setText(strings.stageInstalling());
                    progressBar.setIndeterminate(true);
                    progressPercentLabel.setText("100%");
                }
            }
        });
    }

    private void handleWindowClose() {
        if (downloading) {
            cancelFlag.set(true);
            return;
        }
        outcome = Outcome.CONTINUE_LAUNCH;
        dispose();
    }

    private void installWindowDrag(JComponent dragHandle) {
        final Point[] offset = {null};
        MouseAdapter adapter = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    offset[0] = e.getPoint();
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (offset[0] != null) {
                    Point screen = e.getLocationOnScreen();
                    setLocation(screen.x - offset[0].x, screen.y - offset[0].y);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                offset[0] = null;
            }
        };
        dragHandle.addMouseListener(adapter);
        dragHandle.addMouseMotionListener(adapter);
    }

    private static void openInBrowser(String url) {
        if (url == null || url.isBlank()) {
            return;
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
            }
        } catch (Exception ignored) {
        }
    }

    private static List<Image> loadIcons() {
        List<Image> images = new ArrayList<>(2);
        String[] paths = {
                "/assets/epsilon/textures/icons/icon_16x16.png",
                "/assets/epsilon/textures/icons/icon_32x32.png"
        };
        for (String path : paths) {
            try (InputStream in = UpdateDialog.class.getResourceAsStream(path)) {
                if (in != null) {
                    Image img = ImageIO.read(in);
                    if (img != null) {
                        images.add(img);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return images;
    }

    private static Font resolveUiFont() {
        Set<String> available = Set.of(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        String[] preferred = {
                "Microsoft YaHei UI",
                "PingFang SC",
                "Segoe UI",
                "Noto Sans CJK SC",
                "SansSerif"
        };
        for (String candidate : preferred) {
            if (available.contains(candidate)) {
                return new Font(candidate, Font.PLAIN, 13);
            }
        }
        return new Font(Font.SANS_SERIF, Font.PLAIN, 13);
    }

    private static boolean checkShapeSupport() {
        try {
            GraphicsDevice gd = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
            return gd.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String formatPublishedDate(String iso) {
        if (iso == null || iso.length() < 10) {
            return "";
        }
        return iso.substring(0, 10);
    }

    private static String formatReleaseNotes(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String normalized = raw.replace("\r\n", "\n").replace("\r", "\n");
        StringBuilder out = new StringBuilder();
        for (String line : normalized.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("### ")) {
                out.append(trimmed.substring(4)).append('\n');
            } else if (trimmed.startsWith("## ")) {
                out.append(trimmed.substring(3)).append('\n');
            } else if (trimmed.startsWith("# ")) {
                out.append(trimmed.substring(2)).append('\n');
            } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                out.append("• ").append(trimmed.substring(2)).append('\n');
            } else {
                out.append(trimmed).append('\n');
            }
        }
        String result = out.toString()
                .replaceAll("\\[([^\\]]+)]\\([^)]+\\)", "$1")
                .replace("**", "")
                .replace("`", "")
                .trim();
        return result.isEmpty() ? fallback : result;
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ==================== Custom Painted Components ====================

    private static class RoundedRootPanel extends JPanel {
        private final int radius;

        RoundedRootPanel(int radius) {
            this.radius = radius;
            setOpaque(true);
            setBackground(BG_WINDOW);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth();
                int h = getHeight();
                RoundRectangle2D shape = new RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, radius, radius);

                g2.setColor(BG_WINDOW);
                g2.fill(shape);

                // 顶部柔和主题光晕
                g2.setClip(shape);
                g2.setPaint(new GradientPaint(0, 0, new Color(0x6D, 0x7C, 0xFF, 0x22), 0, 96, new Color(0x11, 0x13, 0x19, 0)));
                g2.fillRect(0, 0, w, 96);
                g2.setClip(null);

                g2.setColor(BORDER_SUBTLE);
                g2.setStroke(new BasicStroke(1f));
                g2.draw(shape);
            } finally {
                g2.dispose();
            }
        }
    }

    private static class RoundedCard extends JPanel {
        private final Color fill;
        private final Color border;
        private final int radius;

        RoundedCard(Color fill, Color border, int radius) {
            this.fill = fill;
            this.border = border;
            this.radius = radius;
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                RoundRectangle2D shape = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, radius, radius);
                g2.setColor(fill);
                g2.fill(shape);
                g2.setColor(border);
                g2.setStroke(new BasicStroke(1f));
                g2.draw(shape);
            } finally {
                g2.dispose();
            }
        }
    }

    private static class IconBadge extends JComponent {
        private final Image icon;

        IconBadge(Image icon) {
            this.icon = icon;
            Dimension size = new Dimension(36, 36);
            setPreferredSize(size);
            setMinimumSize(size);
            setMaximumSize(size);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

                RoundRectangle2D bg = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, 10, 10);
                g2.setColor(BG_ELEVATED);
                g2.fill(bg);
                g2.setColor(BORDER_SUBTLE);
                g2.draw(bg);

                if (icon != null) {
                    g2.drawImage(icon, 6, 6, 24, 24, null);
                } else {
                    g2.setColor(ACCENT);
                    g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 17));
                    g2.drawString("ε", 13, 24);
                }
            } finally {
                g2.dispose();
            }
        }
    }

    private static class VersionTransitionPill extends JPanel {
        VersionTransitionPill(String current, String next, Font baseFont) {
            setOpaque(false);
            setLayout(new FlowLayout(FlowLayout.CENTER, 6, 4));
            setBorder(new EmptyBorder(1, 8, 1, 8));

            JLabel curLabel = new JLabel(current);
            curLabel.setFont(baseFont.deriveFont(Font.PLAIN, 11.5f));
            curLabel.setForeground(TEXT_MUTED);

            JLabel arrow = new JLabel("→");
            arrow.setFont(baseFont.deriveFont(Font.PLAIN, 11.5f));
            arrow.setForeground(TEXT_MUTED);

            JLabel nextLabel = new JLabel(next);
            nextLabel.setFont(baseFont.deriveFont(Font.BOLD, 11.5f));
            nextLabel.setForeground(ACCENT_HOVER);

            add(curLabel);
            add(arrow);
            add(nextLabel);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                RoundRectangle2D pill = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, getHeight(), getHeight());
                g2.setColor(ACCENT_SOFT);
                g2.fill(pill);
                g2.setColor(new Color(0x6D, 0x7C, 0xFF, 0x55));
                g2.draw(pill);
            } finally {
                g2.dispose();
            }
        }
    }

    private static class CloseButton extends JButton {
        private boolean hovered = false;

        CloseButton() {
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(28, 28));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hovered = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (hovered && isEnabled()) {
                    g2.setColor(BG_ELEVATED);
                    g2.fill(new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 8, 8));
                }
                g2.setColor(isEnabled() ? (hovered ? TEXT_PRIMARY : TEXT_MUTED) : new Color(0x44, 0x4A, 0x5B));
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int pad = 9;
                g2.drawLine(pad, pad, getWidth() - pad, getHeight() - pad);
                g2.drawLine(getWidth() - pad, pad, pad, getHeight() - pad);
            } finally {
                g2.dispose();
            }
        }
    }

    private static class ActionButton extends JButton {
        enum Style {
            PRIMARY,
            SECONDARY,
            LINK
        }

        private final Style style;
        private boolean hovered = false;
        private boolean pressed = false;

        ActionButton(String text, Style style, Font baseFont) {
            super(text);
            this.style = style;
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

            if (style == Style.LINK) {
                setFont(baseFont.deriveFont(Font.PLAIN, 12f));
                setForeground(ACCENT_HOVER);
                setMargin(new Insets(0, 2, 0, 2));
                setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
            } else {
                setFont(baseFont.deriveFont(style == Style.PRIMARY ? Font.BOLD : Font.PLAIN, 13f));
                setForeground(style == Style.PRIMARY ? Color.WHITE : TEXT_PRIMARY);
                setBorder(new EmptyBorder(9, 18, 9, 18));
            }

            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hovered = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    pressed = false;
                    repaint();
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    pressed = true;
                    repaint();
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    pressed = false;
                    repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

                if (style == Style.PRIMARY) {
                    RoundRectangle2D rect = new RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 10, 10);
                    Color start = pressed ? ACCENT_PRESSED : (hovered ? ACCENT_HOVER : ACCENT);
                    Color end = pressed ? ACCENT : (hovered ? new Color(0xAA, 0x8C, 0xFF) : ACCENT_END);
                    g2.setPaint(new GradientPaint(0, 0, start, getWidth(), getHeight(), end));
                    g2.fill(rect);
                } else if (style == Style.SECONDARY) {
                    RoundRectangle2D rect = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1f, getHeight() - 1f, 10, 10);
                    g2.setColor(pressed ? BG_CARD : (hovered ? new Color(0x28, 0x2E, 0x40) : BG_ELEVATED));
                    g2.fill(rect);
                    g2.setColor(BORDER_SUBTLE);
                    g2.draw(rect);
                } else if (style == Style.LINK && hovered) {
                    setForeground(TEXT_PRIMARY);
                } else if (style == Style.LINK) {
                    setForeground(ACCENT_HOVER);
                }
            } finally {
                g2.dispose();
            }
            super.paintComponent(g);
        }
    }

    private static class SmoothProgressBar extends JComponent {
        private double progress = 0.0;
        private boolean indeterminate = false;
        private float shimmerOffset = 0f;
        private final Timer shimmerTimer;

        SmoothProgressBar() {
            this.shimmerTimer = new Timer(25, e -> {
                shimmerOffset += 0.028f;
                if (shimmerOffset > 1.35f) {
                    shimmerOffset = -0.35f;
                }
                repaint();
            });
        }

        void setProgress(double value) {
            this.progress = Math.max(0.0, Math.min(1.0, value));
            repaint();
        }

        void setIndeterminate(boolean value) {
            this.indeterminate = value;
            if (value) {
                if (!shimmerTimer.isRunning()) {
                    shimmerTimer.start();
                }
            } else {
                shimmerTimer.stop();
            }
            repaint();
        }

        @Override
        public void removeNotify() {
            shimmerTimer.stop();
            super.removeNotify();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth();
                int h = getHeight();
                RoundRectangle2D track = new RoundRectangle2D.Float(0, 0, w, h, h, h);
                g2.setColor(BG_ELEVATED);
                g2.fill(track);

                g2.setClip(track);
                g2.setPaint(new GradientPaint(0, 0, ACCENT, w, 0, ACCENT_END));
                if (indeterminate) {
                    float barW = w * 0.34f;
                    float x = shimmerOffset * w;
                    g2.fill(new RoundRectangle2D.Float(x, 0, barW, h, h, h));
                } else {
                    float fillW = (float) (w * progress);
                    if (fillW > 0.5f) {
                        g2.fill(new RoundRectangle2D.Float(0, 0, Math.max(fillW, h), h, h, h));
                    }
                }
            } finally {
                g2.dispose();
            }
        }
    }

    private static class StatusCircleIcon extends JComponent {
        private final boolean success;

        StatusCircleIcon(boolean success) {
            this.success = success;
            Dimension size = new Dimension(56, 56);
            setPreferredSize(size);
            setMinimumSize(size);
            setMaximumSize(size);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int s = Math.min(getWidth(), getHeight());
                g2.setColor(success ? SUCCESS_SOFT : DANGER_SOFT);
                g2.fillOval(2, 2, s - 4, s - 4);

                g2.setColor(success ? SUCCESS : DANGER);
                g2.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.drawOval(3, 3, s - 6, s - 6);

                g2.setStroke(new BasicStroke(3.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                if (success) {
                    g2.drawLine(19, 29, 25, 35);
                    g2.drawLine(25, 35, 38, 22);
                } else {
                    g2.drawLine(28, 17, 28, 31);
                    g2.fillOval(26, 36, 4, 4);
                }
            } finally {
                g2.dispose();
            }
        }
    }

    private static class DarkScrollBarUI extends BasicScrollBarUI {
        @Override
        protected void configureScrollBarColors() {
            thumbColor = new Color(0x36, 0x3D, 0x52);
            trackColor = BG_CARD;
        }

        @Override
        protected JButton createDecreaseButton(int orientation) {
            return zeroButton();
        }

        @Override
        protected JButton createIncreaseButton(int orientation) {
            return zeroButton();
        }

        private static JButton zeroButton() {
            JButton button = new JButton();
            button.setPreferredSize(new Dimension(0, 0));
            button.setMinimumSize(new Dimension(0, 0));
            button.setMaximumSize(new Dimension(0, 0));
            return button;
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle trackBounds) {
            // 透明轨道更清爽
        }

        @Override
        protected void paintThumb(Graphics g, JComponent c, Rectangle thumbBounds) {
            if (thumbBounds.isEmpty() || !scrollbar.isEnabled()) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(isThumbRollover() ? new Color(0x4C, 0x55, 0x70) : thumbColor);
                g2.fill(new RoundRectangle2D.Float(
                        thumbBounds.x + 1,
                        thumbBounds.y + 2,
                        thumbBounds.width - 2,
                        thumbBounds.height - 4,
                        6,
                        6
                ));
            } finally {
                g2.dispose();
            }
        }
    }

}
