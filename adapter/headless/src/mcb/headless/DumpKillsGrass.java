package mcb.headless;

/** (survival3) Prints the state names (StateInfo.name) under which grass cannot stay alive (StateInfo.killsGrass). */
public final class DumpKillsGrass {
    public static void main(String[] a) {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        for (int i = 0; i < mcb.build.StateInfo.killsGrass.length; i++) if (mcb.build.StateInfo.killsGrass[i]) System.out.println(mcb.build.StateInfo.name(i));
    }
}
