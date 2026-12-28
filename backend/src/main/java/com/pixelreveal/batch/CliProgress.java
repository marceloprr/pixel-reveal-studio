package com.pixelreveal.batch;

import org.fusesource.jansi.AnsiConsole;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Docked multi-line progress panel at the bottom of the console.
 * <p>
 * Uses a VT scroll region so status notes scroll in the upper area only and can never
 * be overwritten by progress/ETA updates (the failure mode of cursor-up redraws).
 */
final class CliProgress {
    private final PrintStream out;
    private final boolean docked;
    private final int rows;
    private final int panelHeight;
    private final int scrollBottom; // 1-based last row of the scrolling note area
    private final int colWidth;
    private String lastPanel = "";
    private final Map<String, String> lastInfo = new LinkedHashMap<>();
    private long lastFallbackRefreshMs;

    private CliProgress(PrintStream out, boolean docked, int rows, int panelHeight, int colWidth) {
        this.out = out;
        this.docked = docked;
        this.rows = rows;
        this.panelHeight = panelHeight;
        this.scrollBottom = Math.max(3, rows - panelHeight);
        this.colWidth = colWidth;
    }

    static CliProgress open(int jobCount) {
        boolean vt = enableVt();
        PrintStream out = System.out;
        int jobs = Math.max(1, jobCount);
        int panelHeight = 3 + jobs; // top rule + overall + jobs + bottom rule
        int rows = detectRows();
        int cols = detectCols();
        if (rows < panelHeight + 8) rows = panelHeight + 8;

        CliProgress p = new CliProgress(out, vt, rows, panelHeight, Math.max(60, cols - 1));
        if (vt) {
            // Fresh layout: notes above, panel pinned below.
            out.print("\033[2J\033[H");
            out.println("=== Pixel Reveal batch render ===");
            out.println("Rendering " + jobs + " job(s)...");
            out.println();
            // Scroll region = lines 1..scrollBottom; panel occupies the rest.
            out.print("\033[1;" + p.scrollBottom + "r");
            p.drawPanel(blankPanel(panelHeight, p.colWidth));
            // Park cursor at the bottom of the note region for upcoming status lines.
            out.print("\033[" + p.scrollBottom + ";1H");
            out.flush();
        } else {
            out.println("=== Pixel Reveal batch render ===");
            out.println("Rendering " + jobs + " job(s)...");
            out.println("(docked progress unavailable — status notes still print below)");
            out.flush();
        }
        return p;
    }

    void info(String message) {
        if (message == null || message.isBlank()) return;
        writeNotes(List.of(message.trim()));
    }

    void tick(BatchJobState state, Map<String, String> labels, long startedMs) {
        List<String> fresh = drainNotes(state, labels);
        String panel = padPanel(BatchRenderCli.progressBlock(state, labels, startedMs, true), panelHeight, colWidth);
        if (!fresh.isEmpty()) writeNotes(fresh);
        if (docked) {
            if (!panel.equals(lastPanel)) drawPanel(panel);
        } else if (!fresh.isEmpty()) {
            // No VT dock: print a progress snapshot under the new status lines only (no overwrite).
            out.print(panel);
            out.flush();
            lastPanel = panel;
        } else if (!panel.equals(lastPanel) && (lastPanel.isEmpty() || shouldRefreshFallback())) {
            out.print(panel);
            out.flush();
            lastPanel = panel;
            lastFallbackRefreshMs = System.currentTimeMillis();
        }
    }

    void clearScreenAndClose() {
        resetDock();
        out.print("\033[2J\033[H");
        out.flush();
        try {
            new ProcessBuilder("cmd", "/c", "cls").inheritIO().start().waitFor();
        } catch (Exception ignored) {
        }
        uninstallVt();
    }

    void close() {
        resetDock();
        out.flush();
        uninstallVt();
    }

    private void writeNotes(List<String> notes) {
        if (notes == null || notes.isEmpty()) return;
        if (docked) {
            // Print inside the scroll region only — never into the panel rows.
            out.print("\033[" + scrollBottom + ";1H");
            for (String n : notes) out.println(clip(n, colWidth));
            // Scrolling the note region can disturb the panel; redraw it in place.
            drawPanel(lastPanel.isEmpty() ? blankPanel(panelHeight, colWidth) : lastPanel);
        } else {
            for (String n : notes) out.println(clip(n, colWidth));
        }
        out.flush();
    }

    private boolean shouldRefreshFallback() {
        return System.currentTimeMillis() - lastFallbackRefreshMs >= 5_000;
    }

    private void drawPanel(String panel) {
        String normalized = padPanel(panel, panelHeight, colWidth);
        if (docked) {
            int startRow = scrollBottom + 1;
            out.print("\033[" + startRow + ";1H");
            String[] lines = normalized.split("\n", -1);
            // split keeps a trailing empty after final \n — draw exactly panelHeight rows
            int drawn = 0;
            for (String line : lines) {
                if (drawn >= panelHeight) break;
                out.print("\033[2K");
                out.print(clip(line, colWidth));
                drawn++;
                if (drawn < panelHeight) out.print('\n');
            }
            while (drawn < panelHeight) {
                out.print('\n');
                out.print("\033[2K");
                drawn++;
            }
            out.print("\033[" + scrollBottom + ";1H");
        } else {
            // Fallback: print a static snapshot when notes arrive only (avoid spam).
            out.print(normalized);
        }
        out.flush();
        lastPanel = normalized;
    }

    private void resetDock() {
        if (!docked) return;
        out.print("\033[r"); // reset scroll region
        out.print("\033[" + rows + ";1H");
        out.println();
        out.flush();
    }

    private List<String> drainNotes(BatchJobState state, Map<String, String> labels) {
        List<String> fresh = new ArrayList<>();
        for (BatchJobState.ChildJob j : state.jobs) {
            String key = j.projectId + "/" + j.language;
            String name = labels.getOrDefault(j.projectId, j.projectName != null ? j.projectName : j.projectId);
            String label = name + "/" + j.language;
            String stage = j.stage == null ? "" : j.stage.trim();
            String snapshot = j.status + "|" + stage + "|" + (j.error == null ? "" : j.error);
            String prev = lastInfo.put(key, snapshot);
            if (Objects.equals(prev, snapshot)) continue;

            if (j.error != null && !j.error.isBlank()) {
                fresh.add("! " + label + " ERROR: " + j.error);
            } else if (j.status == BatchJobState.ChildStatus.COMPLETED) {
                fresh.add("+ " + label + " completed");
            } else if (j.status == BatchJobState.ChildStatus.FAILED) {
                fresh.add("x " + label + " failed");
            } else if (j.status == BatchJobState.ChildStatus.CANCELLED) {
                fresh.add("- " + label + " cancelled");
            } else if (j.status == BatchJobState.ChildStatus.RUNNING) {
                fresh.add("> " + label + " " + (!stage.isEmpty() ? stage : "running"));
            } else if (prev == null) {
                fresh.add("- " + label + " " + j.status);
            }
        }
        return fresh;
    }

    private static String padPanel(String block, int height, int colWidth) {
        List<String> lines = new ArrayList<>();
        if (block != null && !block.isEmpty()) {
            String normalized = block.endsWith("\n") ? block.substring(0, block.length() - 1) : block;
            for (String line : normalized.split("\n", -1)) lines.add(clip(line, colWidth));
        }
        while (lines.size() < height) lines.add("");
        if (lines.size() > height) lines = new ArrayList<>(lines.subList(0, height));
        StringBuilder sb = new StringBuilder();
        for (String line : lines) sb.append(line).append('\n');
        return sb.toString();
    }

    private static String blankPanel(int height, int colWidth) {
        String empty = " ".repeat(Math.min(colWidth, 20));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < height; i++) sb.append(empty).append('\n');
        return sb.toString();
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, Math.max(0, max - 3)) + "...";
    }

    private static boolean enableVt() {
        if (Boolean.parseBoolean(System.getenv("NO_COLOR"))) return false;
        if ("dumb".equalsIgnoreCase(System.getenv("TERM"))) return false;
        try {
            AnsiConsole.systemInstall();
            return true;
        } catch (Throwable t) {
            return Boolean.parseBoolean(System.getProperty("pixelreveal.ansi", "false"))
                    || System.getenv("WT_SESSION") != null
                    || System.console() != null;
        }
    }

    private static void uninstallVt() {
        try {
            AnsiConsole.systemUninstall();
        } catch (Throwable ignored) {
        }
    }

    private static int detectRows() {
        Integer env = parsePositive(System.getenv("LINES"));
        if (env != null) return env;
        Integer ps = readConsoleInt("[Console]::WindowHeight");
        if (ps != null) return ps;
        return 40;
    }

    private static int detectCols() {
        Integer env = parsePositive(System.getenv("COLUMNS"));
        if (env != null) return env;
        Integer ps = readConsoleInt("[Console]::WindowWidth");
        if (ps != null) return ps;
        return 100;
    }

    private static Integer parsePositive(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            int v = Integer.parseInt(raw.trim());
            return v >= 15 && v <= 300 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer readConsoleInt(String expression) {
        try {
            Process p = new ProcessBuilder("powershell", "-NoProfile", "-Command", expression)
                    .redirectErrorStream(true)
                    .start();
            String out = new String(p.getInputStream().readAllBytes()).trim();
            if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            return parsePositive(out);
        } catch (Exception e) {
            return null;
        }
    }
}
