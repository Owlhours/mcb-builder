package mcb.mod;

import static org.junit.jupiter.api.Assertions.*;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The line at the end of a build that crashed, as the replay recorder reads it. */
class CrashLineTest {
    @Test void aCrashIsAnEnd() {
        String line = "[mcb] hut.schem: " + Job.crashPhase(new ArrayIndexOutOfBoundsException("Index -1 out of bounds")) + " after 20 ticks - FAIL (1 of 1)";
        Matcher m = Pattern.compile("\\[mcb\\] hut\\.\\w+: (finished|stopped)[^-]*- (PASS|FAIL)(.*)").matcher(line);
        assertTrue(m.find(), line);
        assertEquals("FAIL", m.group(2));
    }
}
