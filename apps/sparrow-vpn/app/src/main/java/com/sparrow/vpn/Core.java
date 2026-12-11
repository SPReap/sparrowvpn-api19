package com.sparrow.vpn;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Starts the bundled executables (sing-box and our helper) from nativeLibraryDir. */
public class Core {
    public static final String SINGBOX = "libsingbox.so";
    public static final String HELPER = "libsprhelper.so";

    public static File exe(Context c, String lib) throws IOException {
        File f = new File(c.getApplicationInfo().nativeLibraryDir, lib);
        if (!f.exists()) throw new IOException("нет файла " + lib + " для этого процессора");
        return f;
    }

    /** Runs a program in the background; its output goes to files/<logName>. */
    public static Process start(Context c, String lib, String logName, String... args) throws IOException {
        List<String> cmd = new ArrayList<String>();
        cmd.add(exe(c, lib).getAbsolutePath());
        for (String a : args) cmd.add(a);
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true).directory(c.getFilesDir());
        final Process p = pb.start();
        rememberPid(c, p);
        final File log = new File(c.getFilesDir(), logName);
        new Thread(new Runnable() {
            public void run() {
                OutputStream out = null;
                try {
                    out = new FileOutputStream(log, false);
                    copy(p.getInputStream(), out, 2 << 20);
                } catch (IOException ignored) {
                } finally {
                    try { if (out != null) out.close(); } catch (IOException ignored) { }
                }
            }
        }).start();
        return p;
    }

    /** Runs a program and waits; returns stdout, throws with stderr text on a non-zero exit. */
    public static String run(Context c, String lib, int maxBytes, String... args) throws Exception {
        List<String> cmd = new ArrayList<String>();
        cmd.add(exe(c, lib).getAbsolutePath());
        for (String a : args) cmd.add(a);
        final Process p = new ProcessBuilder(cmd).directory(c.getFilesDir()).start();
        final ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread t = new Thread(new Runnable() {
            public void run() {
                try { copy(p.getErrorStream(), err, 64 << 10); } catch (IOException ignored) { }
            }
        });
        t.start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        copy(p.getInputStream(), out, maxBytes);
        int code = p.waitFor();
        t.join(2000);
        if (code != 0) {
            String e = err.toString("UTF-8").trim();
            throw new Exception(e.isEmpty() ? "код выхода " + code : e);
        }
        return out.toString("UTF-8");
    }

    static void copy(InputStream in, OutputStream out, int limit) throws IOException {
        byte[] buf = new byte[8192];
        int total = 0, n;
        while ((n = in.read(buf)) > 0) {
            if (total < limit) {
                int w = Math.min(n, limit - total);
                out.write(buf, 0, w);
                out.flush();
                total += w;
            }
        }
    }

    public static String tail(Context c, String logName, int maxChars) {
        File f = new File(c.getFilesDir(), logName);
        if (!f.exists()) return "";
        try {
            RandomAccessFile r = new RandomAccessFile(f, "r");
            long len = r.length();
            long from = Math.max(0, len - maxChars);
            byte[] b = new byte[(int) (len - from)];
            r.seek(from);
            r.readFully(b);
            r.close();
            return new String(b, "UTF-8").trim();
        } catch (IOException e) {
            return "";
        }
    }

    // --- leftover processes after the app was killed ---

    static void rememberPid(Context c, Process p) {
        try {
            Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            int pid = f.getInt(p);
            FileOutputStream o = new FileOutputStream(new File(c.getFilesDir(), "pids"), true);
            o.write((pid + "\n").getBytes("UTF-8"));
            o.close();
        } catch (Throwable ignored) {
        }
    }

    public static void killLeftovers(Context c) {
        File f = new File(c.getFilesDir(), "pids");
        if (!f.exists()) return;
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            copy(in, b, 1 << 16);
            in.close();
            for (String s : b.toString("UTF-8").split("\n")) {
                try {
                    int pid = Integer.parseInt(s.trim());
                    if (pid != android.os.Process.myPid() && isOurChild(pid)) android.os.Process.killProcess(pid);
                } catch (Exception ignored) { }
            }
        } catch (IOException ignored) {
        }
        f.delete();
    }

    /** Only kill a pid that is still one of our executables (pids get reused). */
    static boolean isOurChild(int pid) {
        try {
            FileInputStream in = new FileInputStream("/proc/" + pid + "/cmdline");
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            copy(in, b, 4096);
            in.close();
            String cmd = b.toString("UTF-8");
            return cmd.contains(SINGBOX) || cmd.contains(HELPER);
        } catch (IOException e) {
            return false;
        }
    }
}
