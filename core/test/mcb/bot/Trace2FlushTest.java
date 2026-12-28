package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The trace files hold everything written when the process ends through System.exit. */
class Trace2FlushTest {
    /** Run in a process of its own: the trace is switched on by an environment variable. */
    public static class Main {
        public static void main(String[] a) { Trace2.open(); System.exit(0); }
    }

    private static String at(Class<?> c) throws Exception { return new File(c.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath(); }

    @Test void nothingIsLostAtSystemExit(@TempDir Path dir) throws Exception {
        ProcessBuilder b = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
            at(Trace2.class) + File.pathSeparator + at(Main.class) + File.pathSeparator + at(it.unimi.dsi.fastutil.ints.IntOpenHashSet.class), Main.class.getName());
        b.environment().put("MCB_TRACE2", dir.resolve("t").toString());
        assertEquals(0, b.inheritIO().start().waitFor());
        assertTrue(Files.readString(dir.resolve("t.routes.tsv")).startsWith("t0\tt1"), "routes");
        assertTrue(Files.readString(dir.resolve("t.cells.tsv")).startsWith("t\tph"), "cells");
    }
}
