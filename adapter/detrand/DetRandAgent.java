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
    static final boolean SYNC = System.getenv("MCB_SURV_DET") != null;
    static final ClassDesc HOOK = ClassDesc.of("DetRandHook"), RS = ClassDesc.of("net.minecraft.util.RandomSource");
    public static void premain(String args, Instrumentation inst) {
        if (System.getenv("MCB_DETPROBE") != null) System.err.println("detidh premain " + System.identityHashCode(new Object()));
        inst.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader l, String name, Class<?> c, ProtectionDomain pd, byte[] in) {
                try {
                    if ("net/minecraft/world/level/levelgen/RandomSupport".equals(name)) return patch(in, "generateUniqueSeed", name);
                    // (javaspeed, owner item 6; MODEL CHANGE, MCBX_DETSHUFFLE=1) vanilla shuffles with java.util.Collections'
                    // own static Random (seeded from System.nanoTime) in two behaviours: villagers' InsideBrownianWalk and
                    // LongJumpToRandomPos; the shuffle takes a random of its own that the harness reseeds per server
                    if (DETSHUFFLE && SHUFFLERS.contains(name)) return shuffle(in, name);
                    if ("net/minecraft/world/level/block/Block".equals(name)) return SYNC ? strongCaches(in, name) : patch(in, "popResource", name);
                    if ("net/minecraft/world/entity/item/ItemEntity".equals(name)) return patch(in, "<init>", name);
                    if ("net/minecraft/world/entity/Entity".equals(name)) return patch(in, "<init>", name);
                    // (simsurv, MCB_SURV_DET) every background / IO task runs on the thread that submits it (DetRandHook.exec)
                    if (SYNC && "net/minecraft/TracingExecutor".equals(name)) return forNameSelf(patch(in, "", name));
                    // (simsurv, MCB_SURV_DET) hash sets / maps iterated in identity-hash order -> insertion order
                    if (SYNC && ORDERED.contains(name) && System.getenv("MCB_SURV_DET_NOORDER") == null) return ordered(in, name);
                    // (simsurv, MCB_SURV_DET) region files without DSYNC: chunk saving now runs on the server thread, and every
                    // synchronous write cost a disk flush there (durability only; nothing in the game reads it)
                    if (SYNC && "net/minecraft/server/MinecraftServer".equals(name)) return noSyncWrites(in);
                    // (simsurv, MCB_SURV_DET) interners / caches with weak or soft references -> strong (see strongCaches)
                    if (SYNC && STRONG.contains(name) && !ORDERED.contains(name)) return strongCaches(in, name);
                    // (simsurv DET diagnostics) MCB_DET_HTRACE=owner#method,...: identity hashes each traced call asked for
                    if (!HTRACE.isEmpty() && htraceSet(name) != null) return htrace(in, name);
                    // (simsurv, MCB_SURV_DET) thread-local randoms: the world spawn search's start offset, Level.randValue
                    if (SYNC && ("net/minecraft/server/level/PlayerSpawnFinder".equals(name) || "net/minecraft/world/level/Level".equals(name))) return patch(in, "<init>", name);
                } catch (Throwable t) { t.printStackTrace(); }
                return null;
            }
        });
    }
    static final boolean DETSHUFFLE = "1".equals(System.getenv("MCBX_DETSHUFFLE"));
    static final java.util.Set<String> SHUFFLERS = java.util.Set.of("net/minecraft/world/entity/ai/behavior/InsideBrownianWalk", "net/minecraft/world/entity/ai/behavior/LongJumpToRandomPos");
    static byte[] shuffle(byte[] in, String cls) {
        ClassFile cf = ClassFile.of();
        int[] n = {0};
        byte[] out = cf.transformClass(cf.parse(in), ClassTransform.transformingMethodBodies(m -> true, (cb, e) -> {
            if (e instanceof InvokeInstruction ii && ii.opcode() == Opcode.INVOKESTATIC && ii.owner().asInternalName().equals("java/util/Collections")
                && ii.name().equalsString("shuffle") && ii.typeSymbol().parameterCount() == 1) {
                cb.invokestatic(HOOK, "shuffle", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("java.util.List"))); n[0]++;
            } else cb.with(e);
        }));
        System.err.println("detrand: " + cls + " Collections.shuffle(List) -> DetRandHook.shuffle (" + n[0] + ", MCBX_DETSHUFFLE)");
        return out;
    }
    /** TracingExecutor.forName(name) returns its raw ExecutorService outside the IDE / Tracy: make it return the
     *  TracingExecutor itself (whose execute is patched) instead. */
    static byte[] forNameSelf(byte[] in) {
        ClassFile cf = ClassFile.of();
        int[] n = {0};
        byte[] out = cf.transformClass(cf.parse(in), ClassTransform.transformingMethodBodies(
            m -> m.methodName().equalsString("forName"),
            (cb, e) -> {
                if (e instanceof FieldInstruction fi && fi.opcode() == Opcode.GETFIELD && fi.name().equalsString("service")) n[0]++;
                else if (SYNC && e instanceof InvokeInstruction ii && ii.name().equalsString("createThreadLocalInstance") && ii.typeSymbol().parameterCount() == 0) { cb.invokestatic(HOOK, "fixedRandom", MethodTypeDesc.of(RS)); n[0]++; }
                else cb.with(e);
            }));
        System.err.println("detrand: net/minecraft/TracingExecutor.forName returns itself (" + n[0] + ")");
        return out;
    }
    /** Classes whose identity-hashed collections are made insertion-ordered (MCB_SURV_DET): DistanceManager's
     *  chunksToUpdateFutures (the order chunk futures, hence world generation steps, are scheduled), ServerLevel's
     *  navigatingMobs, ServerChunkCache's chunkHoldersToBroadcast; mob AI: Brain's memories / activities, GateBehavior. */
    static final java.util.Set<String> ORDERED = new java.util.HashSet<>(java.util.Arrays.asList(
        (System.getenv().getOrDefault("MCB_SURV_DET_ORDERED", "") + ",net/minecraft/server/level/DistanceManager,net/minecraft/server/level/ServerLevel,net/minecraft/server/level/ServerChunkCache,net/minecraft/world/entity/ai/Brain,net/minecraft/world/entity/ai/behavior/GateBehavior,net/minecraft/world/entity/ai/village/poi/PoiSection").split(",")));
    static final java.util.Map<String, String> SWAP = java.util.Map.of(
        "java/util/HashMap", "java/util/LinkedHashMap", "java/util/HashSet", "java/util/LinkedHashSet",
        "it/unimi/dsi/fastutil/objects/ReferenceOpenHashSet", "it/unimi/dsi/fastutil/objects/ReferenceLinkedOpenHashSet",
        "it/unimi/dsi/fastutil/objects/ObjectOpenHashSet", "it/unimi/dsi/fastutil/objects/ObjectLinkedOpenHashSet");
    static byte[] ordered(byte[] in, String cls) {
        ClassFile cf = ClassFile.of();
        int[] n = {0};
        byte[] out = cf.transformClass(cf.parse(in), ClassTransform.transformingMethodBodies(
            m -> true,
            (cb, e) -> {
                if (e instanceof NewObjectInstruction no && SWAP.containsKey(no.className().asInternalName())) { cb.new_(ClassDesc.ofInternalName(SWAP.get(no.className().asInternalName()))); n[0]++; }
                else if (e instanceof InvokeInstruction ii && ii.opcode() == Opcode.INVOKESPECIAL && ii.name().equalsString("<init>") && SWAP.containsKey(ii.owner().asInternalName()))
                    cb.invokespecial(ClassDesc.ofInternalName(SWAP.get(ii.owner().asInternalName())), "<init>", ii.typeSymbol());
                else if (e instanceof InvokeInstruction ii && ii.opcode() == Opcode.INVOKESTATIC && ii.owner().asInternalName().equals("com/google/common/collect/Maps") && ii.name().equalsString("newHashMap") && ii.typeSymbol().parameterCount() == 0) {
                    cb.invokestatic(ii.owner().asSymbol(), "newLinkedHashMap", MethodTypeDesc.of(ClassDesc.of("java.util.LinkedHashMap"))); n[0]++; }
                else if (e instanceof InvokeInstruction ii && ii.opcode() == Opcode.INVOKESTATIC && ii.owner().asInternalName().equals("com/google/common/collect/Sets") && ii.name().equalsString("newHashSet") && ii.typeSymbol().parameterCount() == 0) {
                    cb.invokestatic(ii.owner().asSymbol(), "newLinkedHashSet", MethodTypeDesc.of(ClassDesc.of("java.util.LinkedHashSet"))); n[0]++; }
                else cb.with(e);
            }));
        System.err.println("detrand: " + cls + " hash collections insertion-ordered (" + n[0] + ")");
        return out;
    }
    /** ResourceKey interns its keys in a weak-valued map and has no hashCode of its own: a key the GC collected comes back
     *  as a new object with a new identity hash, so how many identity hashes the server thread asks for (and every
     *  hash-ordered collection after that) depended on when the GC ran. The same for TagKey's weak interner, the soft
     *  EncoderCache and Block's weak-keyed shape cache. Made strong (all bounded: registry keys, tags, maximumSize). */
    static final java.util.Set<String> STRONG = java.util.Set.of("net/minecraft/resources/ResourceKey", "net/minecraft/tags/TagKey",
        "net/minecraft/util/EncoderCache", "net/minecraft/world/level/block/Block");
    static byte[] strongCaches(byte[] in, String cls) {
        if (cls.endsWith("/Block")) in = patch(in, "popResource", cls);  // Block also has the DETRAND drop patch
        ClassFile cf = ClassFile.of();
        int[] n = {0};
        byte[] out = cf.transformClass(cf.parse(in), ClassTransform.transformingMethodBodies(m -> true, (cb, e) -> {
            if (e instanceof InvokeInstruction ii && (ii.owner().asInternalName().endsWith("/MapMaker") || ii.owner().asInternalName().endsWith("/CacheBuilder"))
                && (ii.name().equalsString("weakValues") || ii.name().equalsString("weakKeys") || ii.name().equalsString("softValues"))) n[0]++;  // receiver stays on the stack as the result
            else if (e instanceof InvokeInstruction ii && ii.owner().asInternalName().endsWith("/Interners") && ii.name().equalsString("newWeakInterner")) { cb.invokestatic(ii.owner().asSymbol(), "newStrongInterner", ii.typeSymbol()); n[0]++; }
            else cb.with(e);
        }));
        System.err.println("detrand: " + cls + " weak/soft caches made strong (" + n[0] + ")");
        return out;
    }
    static final java.util.Map<String, java.util.Set<String>> HTRACE = new java.util.HashMap<>();
    static {
        String v = System.getenv("MCB_DET_HTRACE");
        if (v != null) for (String e : v.split(",")) { String[] p = e.trim().split("#"); if (p.length == 2) HTRACE.computeIfAbsent(p[0].replace('.', '/'), k -> new java.util.HashSet<>()).add(p[1]); }
    }
    static java.util.Set<String> htraceSet(String cls) {
        java.util.Set<String> s = HTRACE.get(cls);
        if (s != null) return s;
        for (var e : HTRACE.entrySet()) if (e.getKey().endsWith("*") && cls.startsWith(e.getKey().substring(0, e.getKey().length() - 1))) return e.getValue();
        return null;
    }
    static byte[] htrace(byte[] in, String cls) {
        ClassFile cf = ClassFile.of();
        java.util.Set<String> ms = htraceSet(cls);
        int[] n = {0};
        byte[] out = cf.transformClass(cf.parse(in), (clb, ce) -> {
            if (ce instanceof MethodModel mm && (ms.contains(mm.methodName().stringValue()) || ms.contains("*")) && mm.code().isPresent() && !mm.methodName().stringValue().startsWith("<")) {
                String label = cls.substring(cls.lastIndexOf('/') + 1) + "." + mm.methodName().stringValue();
                n[0]++;
                clb.transformMethod(mm, MethodTransform.transformingCode(new CodeTransform() {
                    @Override public void atStart(CodeBuilder cb) { cb.invokestatic(HOOK, "hEnter", MethodTypeDesc.of(ConstantDescs.CD_void)); }
                    @Override public void accept(CodeBuilder cb, CodeElement e) {
                        if (e instanceof ReturnInstruction) { cb.ldc(label); cb.invokestatic(HOOK, "hExit", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String)); }
                        cb.with(e);
                    }
                }));
            } else clb.with(ce);
        });
        System.err.println("detrand: htrace " + cls + " (" + n[0] + " methods)");
        return out;
    }
    static byte[] noSyncWrites(byte[] in) {
        ClassFile cf = ClassFile.of();
        int[] n = {0};
        byte[] out = cf.transformClass(cf.parse(in), ClassTransform.transformingMethodBodies(
            m -> m.methodName().equalsString("forceSynchronousWrites"),
            (cb, e) -> {
                if (e instanceof ConstantInstruction ci && ci.opcode() == Opcode.ICONST_1) { cb.iconst_0(); n[0]++; }
                else cb.with(e);
            }));
        System.err.println("detrand: net/minecraft/server/MinecraftServer.forceSynchronousWrites false (" + n[0] + ")");
        return out;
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
                else if (e instanceof InvokeInstruction ii && cls.endsWith("TracingExecutor") && ii.owner().asInternalName().equals("java/util/concurrent/ExecutorService") && ii.name().equalsString("execute")) { cb.invokestatic(HOOK, "exec", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("java.util.concurrent.ExecutorService"), ClassDesc.of("java.lang.Runnable"))); n[0]++; }
                else if (SYNC && e instanceof InvokeInstruction ii && ii.name().equalsString("createThreadLocalInstance") && ii.typeSymbol().parameterCount() == 0) { cb.invokestatic(HOOK, "fixedRandom", MethodTypeDesc.of(RS)); n[0]++; }
                else cb.with(e);
            }));
        System.err.println("detrand: " + cls + "." + method + " patched (" + n[0] + ")");
        return out;
    }
}
