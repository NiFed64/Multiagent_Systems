package cw.util;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Запись прогонов в Coursework/results.
 *
 * open(label)  — открыть файл <label>-<timestamp>.log, весь вывод Log дублируется туда;
 * close()      — закрыть файл;
 * appendSummary(header, row) — дописать строку в общий summary.csv.
 */
public final class Results {

    private static final Path DIR = Paths.get("Coursework", "results");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private static PrintWriter out;
    private static String label = "manual";
    private static Path current;

    public static synchronized void open(String baseLabel) {
        close();
        try {
            Files.createDirectories(DIR);
            label = sanitize(baseLabel);
            current = DIR.resolve(label + "-" + LocalDateTime.now().format(TS) + ".log");
            out = new PrintWriter(Files.newBufferedWriter(current, StandardCharsets.UTF_8), true);
            System.out.println("[RESULTS] recording -> " + current);
        } catch (IOException e) {
            System.out.println("[RESULTS] cannot open file: " + e.getMessage());
            out = null;
            current = null;
        }
    }

    public static synchronized void close() {
        if (out != null) {
            out.flush();
            out.close();
            System.out.println("[RESULTS] saved -> " + current);
            out = null;
            current = null;
        }
    }

    public static synchronized void write(String line) {
        if (out != null) {
            out.println(line);
        }
    }

    public static synchronized boolean isOpen() {
        return out != null;
    }

    public static synchronized String label() {
        return label;
    }

    public static synchronized String path() {
        return current == null ? "-" : current.toString();
    }

    public static synchronized void appendSummary(String header, String row) {
        try {
            Files.createDirectories(DIR);
            Path csv = DIR.resolve("summary.csv");
            boolean fresh = !Files.exists(csv);

            try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(csv, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND), true)) {
                if (fresh) {
                    w.println(header);
                }
                w.println(row);
            }
        } catch (IOException e) {
            System.out.println("[RESULTS] cannot append summary: " + e.getMessage());
        }
    }

    private static String sanitize(String s) {
        if (s == null || s.isEmpty()) {
            return "run";
        }
        return s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private Results() {
    }
}