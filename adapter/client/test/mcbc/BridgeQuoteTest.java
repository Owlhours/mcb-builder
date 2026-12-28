package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.StringArgumentType;
import org.junit.jupiter.api.Test;

/** The panel's build and gather commands with file names that the command takes only in quotes. */
class BridgeQuoteTest {
    @Test void oddNamesAreQuoted() throws Exception {
        for (String name : new String[] {"My House.litematic", "house(1).schem", "a 1 2 3.nbt", "say \"hi\".schem"}) for (String verb : new String[] {"build", "gather"}) {
            String sent = McbcBridge.quoted(verb + " " + name + " -5 64 12");
            StringReader r = new StringReader(sent.substring(verb.length() + 1));
            assertEquals(name, StringArgumentType.string().parse(r), sent);
            assertEquals(" -5 64 12", r.getRemaining());
        }
    }

    @Test void theRestIsSentAsItWas() {
        for (String s : new String[] {"build house_1.schem -5 64 12", "supply remove 1 2 3", "pause", "supply here"}) assertEquals(s, McbcBridge.quoted(s));
    }
}
