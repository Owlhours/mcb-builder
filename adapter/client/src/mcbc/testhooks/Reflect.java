package mcbc.testhooks;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Reflection for the few private game fields the hook reads (chat history). Test-hook only: keeping this out of mixins keeps
 * the release path free of any hook code. Minecraft 26.x ships unobfuscated, so the names are stable.
 */
final class Reflect {
    private Reflect() {
    }

    static Object field(Object target, String name) {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            }
            catch (NoSuchFieldException next) {
                // keep walking up
            }
            catch (IllegalAccessException denied) {
                throw new IllegalStateException("cannot read " + name + ": " + denied.getMessage());
            }
        }
        throw new IllegalStateException("no field " + name + " on " + target.getClass().getName());
    }

    static Object call(Object target, String name, Class<?>[] types, Object... args) {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Method method = type.getDeclaredMethod(name, types);
                method.setAccessible(true);
                return method.invoke(target, args);
            }
            catch (NoSuchMethodException next) {
                // keep walking up
            }
            catch (ReflectiveOperationException failed) {
                Throwable cause = failed.getCause() == null ? failed : failed.getCause();
                throw new IllegalStateException(name + " failed: " + cause, cause);
            }
        }
        throw new IllegalStateException("no method " + name + " on " + target.getClass().getName());
    }
}
