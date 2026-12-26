package mcbc;

import java.io.IOException;
import java.nio.file.Path;
import mcb.mc.GameItems;
import mcb.mc.GameStates;
import mcb.schem.Filling;
import mcb.schem.Schem;
import mcb.schem.SchemContents;

/** A schematic file as the client's builds take it: its blocks, and with {@link #fill} on what goes into and onto them. */
final class SchemFile {
    private SchemFile() { }

    /** -Dmcbc.fill=on (MCBC_FILL=on), off by default until it has run in a game: the build's dispensers, droppers and the hoppers that matter get
     *  their items and its rails their minecarts . Off: the contents are not even read. */
    static boolean fill() { return "on".equalsIgnoreCase(System.getProperty("mcbc.fill", System.getenv().getOrDefault("MCBC_FILL", "off"))); }

    static Schem read(Path file) throws IOException {
        Schem s = GameStates.reader().read(file);
        if (fill()) s.filling = contents(file);
        return s;
    }

    /** (a file whose blocks can be read is built, whatever is wrong with the rest of it) */
    private static Filling contents(Path file) {
        try { return Filling.of(SchemContents.read(file), new GameItems()); }
        catch (IOException | RuntimeException e) { McbcMod.LOG.warn("[mcbc] contents of " + file.getFileName(), e); return Filling.unread(String.valueOf(e.getMessage())); }
    }

    /** For the plan: how much of it there is to fill; null for nothing. */
    static String line(Schem s) {
        if (s.filling == null || s.filling.boxes.isEmpty() && s.filling.carts.isEmpty()) return null;
        int b = s.filling.boxes.size(), c = s.filling.carts.size();
        return "Contents: after the last block it fills " + b + (b == 1 ? " container" : " containers") + " and puts " + c + (c == 1 ? " minecart" : " minecarts")
            + " on the rails. What they take is in the materials; what there is too little of is left out and named at the end.";
    }
}
