package mcb.headless;

/** (survival3) Prints the state names (StateInfo.name) under which grass cannot stay alive (StateInfo.killsGrass). */
public final class DumpKillsGrass {
    public static void main(String[] a) throws Exception {
        try { mcb.env.Env.boot(java.nio.file.Paths.get(System.getProperty("java.io.tmpdir"), "dkg-" + ProcessHandle.current().pid())); } catch (Exception e) { throw new RuntimeException(e); }
        mcb.build.StateInfo.init();
        for (int i = 0; i < mcb.build.StateInfo.killsGrass.length; i++) if (mcb.build.StateInfo.killsGrass[i]) System.out.println("KG " + mcb.build.StateInfo.name(i));
            System.exit(0);
    }
}
