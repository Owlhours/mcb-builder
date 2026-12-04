import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.lang.constant.*;
import java.lang.instrument.*;
import java.security.ProtectionDomain;
/** -javaagent (huge experiment, MCB_DETRAND): makes item drops repeatable. (1) RandomSupport.generateUniqueSeed()
 *  without System.nanoTime(); (2) the randoms a drop is spawned with (Block.popResource* offsets, ItemEntity's initial
 *  motion) come from DetRandHook.rng(), a single random reseeded at each run's start, instead of the level's random
 *  (which async chunk ticking draws from a varying number of times) and the entity's own. Done at class load, so the
 *  classes keep the signed jar's code source. */
public class DetRandAgent {
    static final ClassDesc HOOK = ClassDesc.of("DetRandHook"), RS = ClassDesc.of("net.minecraft.util.RandomSource");
    public static void premain(String args, Instrumentation inst) {
        inst.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader l, String name, Class<?> c, ProtectionDomain pd, byte[] in) {
                try {
                    if ("net/minecraft/world/level/levelgen/RandomSupport".equals(name)) return patch(in, "generateUniqueSeed", name);
                    if ("net/minecraft/world/level/block/Block".equals(name)) return patch(in, "popResource", name);
                    if ("net/minecraft/world/entity/item/ItemEntity".equals(name)) return patch(in, "<init>", name);
                    if ("net/minecraft/world/entity/Entity".equals(name)) return patch(in, "<init>", name);
                } catch (Throwable t) { t.printStackTrace(); }
                return null;
            }
        });
    }
    static byte[] patch(byte[] in, String method, String cls) {
        ClassFile cf = ClassFile.of();
        int[] n = {0};
        byte[] out = cf.transformClass(cf.parse(in), ClassTransform.transformingMethodBodies(
            m -> m.methodName().stringValue().startsWith(method),
            (cb, e) -> {
                if (e instanceof InvokeInstruction ii && ii.owner().asInternalName().equals("java/lang/System") && ii.name().equalsString("nanoTime")) { cb.lconst_0(); n[0]++; }
                else if (e instanceof InvokeInstruction ii && ii.name().equalsString("getRandom") && ii.typeSymbol().parameterCount() == 0 && !cls.endsWith("RandomSupport")) { cb.pop(); cb.invokestatic(HOOK, "rng", MethodTypeDesc.of(RS)); n[0]++; }
                else if (e instanceof FieldInstruction fi && fi.opcode() == Opcode.GETFIELD && fi.name().equalsString("random") && cls.endsWith("ItemEntity")) { cb.pop(); cb.invokestatic(HOOK, "rng", MethodTypeDesc.of(RS)); n[0]++; }
                else if (e instanceof InvokeInstruction ii && cls.endsWith("/Entity") && ii.name().equalsString("create") && ii.owner().asInternalName().equals("net/minecraft/util/RandomSource") && ii.typeSymbol().parameterCount() == 0) { cb.invokestatic(HOOK, "entityRandom", MethodTypeDesc.of(RS)); n[0]++; }
                else cb.with(e);
            }));
        System.err.println("detrand: " + cls + "." + method + " patched (" + n[0] + ")");
        return out;
    }
}
