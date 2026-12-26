package mcb.schem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Independent check of the census: counting twice, losing lines, losing files. */
class CheckCensusTest {
    @TempDir Path dir;

    /** Two runs on one directory at once (the first one was thought dead): each file ends up in the journal twice. The tables must not count it twice. */
    @Test
    void aFileThatIsTwiceInTheJournalCountsOnce() throws Exception {
        Files.write(dir.resolve("a.litematic"), SchemContentsTest.litematic());
        Path list = Files.write(dir.resolve("files.txt"), List.of(dir.resolve("a.litematic").toString())), out = dir.resolve("out");
        ContentsCensus.run(list, out, 1, ContentsCensusTest.QUIET);
        List<String> once = Files.readAllLines(out.resolve("kinds.tsv"));
        byte[] j = Files.readAllBytes(out.resolve("journal.tsv")), twice = new byte[2 * j.length];
        System.arraycopy(j, 0, twice, 0, j.length); System.arraycopy(j, 0, twice, j.length, j.length);
        Files.write(out.resolve("journal.tsv"), twice);
        ContentsCensus.run(list, out, 1, ContentsCensusTest.QUIET);
        assertEquals(once, Files.readAllLines(out.resolve("kinds.tsv")));
        assertTrue(Files.readAllLines(out.resolve("summary.txt")).get(0).startsWith("1 builds listed, 1 read"));
    }

    /** A write that failed half way (disk full) followed by another thread's whole write: the first file's lines stay in and are counted again after the restart. */
    @Test
    void halfAWriteBeforeAnotherFilesLines() throws Exception {
        Files.write(dir.resolve("a.litematic"), SchemContentsTest.litematic());
        Files.write(dir.resolve("b.schem"), SchemContentsTest.sponge(2));
        Path list = Files.write(dir.resolve("files.txt"), List.of(dir.resolve("a.litematic").toString(), dir.resolve("b.schem").toString())), whole = dir.resolve("whole"), cut = dir.resolve("cut");
        ContentsCensus.run(list, whole, 1, ContentsCensusTest.QUIET);
        String j = Files.readString(whole.resolve("journal.tsv"));
        int a = j.indexOf("\nF\ta\t") + 1, end = j.indexOf('\n', a) + 1;   // file a's lines, then file b's
        Files.createDirectories(cut);
        Files.writeString(cut.resolve("journal.tsv"), j.substring(0, a - 5) + j.substring(end));   // (a stopped 5 bytes before its F line)
        ContentsCensus.run(list, cut, 1, ContentsCensusTest.QUIET);
        assertEquals(Files.readAllLines(whole.resolve("kinds.tsv")), Files.readAllLines(cut.resolve("kinds.tsv")));
    }

    /** Two files of one name in different directories or formats are two files; a plain list must not drop one silently. (files.txt of the corpus has 1,054 such paths.) */
    @Test
    void sameNameInTwoDirectories() throws IOException {
        Path f = Files.write(dir.resolve("list"), List.of("/raw/ab12.litematic", "/converted/ab12.schem"));
        assertEquals(2, ContentsCensus.jobs(f).size());
    }

    /** A file that could not be opened for now (rights, too many open files, an I/O error of the disk) is not done, and its name is no reason to count by. */
    @Test
    void filesThatCouldNotBeOpened() {
        assertEquals(ContentsCensus.reason(new AccessDeniedException("/raw/abcd.schem")), ContentsCensus.reason(new AccessDeniedException("/raw/efab.schem")));
    }
}
