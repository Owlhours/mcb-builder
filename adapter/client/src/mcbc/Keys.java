package mcbc;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/** Physical key and mouse-button state, independent of screens and of what the key mappings think. */
public final class Keys {
    private Keys() { }

    public static boolean isKeyPressed(int key) {
        return InputConstants.isKeyDown(Minecraft.getInstance().getWindow(), key);
    }

    /** For the tests, which have no window to ask: which mappings are held. Null in the game. */
    static java.util.function.Predicate<KeyMapping> held;

    /** The key or mouse button bound to this mapping is held down right now. */
    public static boolean isPressed(KeyMapping mapping) {
        if (held != null) return held.test(mapping);
        InputConstants.Key key = InputConstants.getKey(mapping.saveString());
        if (key == null || key.getValue() < 0) return false;
        if (key.getType() == InputConstants.Type.MOUSE)
            return GLFW.glfwGetMouseButton(Minecraft.getInstance().getWindow().handle(), key.getValue()) == GLFW.GLFW_PRESS;
        if (key.getType() == InputConstants.Type.KEYSYM) return isKeyPressed(key.getValue());
        return false;
    }
}
