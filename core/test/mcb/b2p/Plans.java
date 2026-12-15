package mcb.b2p;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hand-made valid plans for the tests: the worked examples of SPEC §11 (with this spec's own plans where §11 gives
 * them step by step, and a valid plan of the stated shape where it pins only the signature) and a few small
 * fixtures for lift shapes and returns. Worlds follow §9: a terrain plate at y = 0 over the whole working box (R
 * grown by 2, levels yMin-1 .. yMax+3).
 */
final class Plans {
    private Plans() { }

    /** A world: schematic cells "x,y,z" (a trailing ",S" makes a STRUCT cell), attached cells "x,y,z>sx,sy,sz". */
    static B2p world(int[] start, String... cells) {
        B2p t = new B2p();
        List<Long> schem = new ArrayList<>(), all = new ArrayList<>();
        for (String c : cells) {
            if (c.contains(">")) {
                String[] p = c.split(">");
                long a = k(p[0]), s = k(p[1]);
                t.attach.put(a, s);
                schem.add(a); all.add(a);
                continue;
            }
            boolean struct = c.endsWith(",S");
            long k = k(struct ? c.substring(0, c.length() - 2) : c);
            t.cells.put(k, struct ? B2p.Role.STRUCT : B2p.Role.SCHEM);
            if (!struct) schem.add(k);
            all.add(k);
        }
        int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE, y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE;
        for (long k : schem) { x0 = Math.min(x0, B2p.kx(k)); x1 = Math.max(x1, B2p.kx(k)); z0 = Math.min(z0, B2p.kz(k)); z1 = Math.max(z1, B2p.kz(k)); }
        for (long k : all) { y0 = Math.min(y0, B2p.ky(k)); y1 = Math.max(y1, B2p.ky(k)); }
        // the box reaches down to the plate even when the lowest cell floats (the lone-cell fixtures)
        t.box = new int[] {x0 - 2, Math.min(0, y0 - 1), z0 - 2, x1 + 2, y1 + 3, z1 + 2};
        t.plates.add(new int[] {0, x0 - 2, z0 - 2, x1 + 2, z1 + 2});
        t.start = start;
        return t;
    }

    static long k(String s) {
        String[] p = s.split(",");
        return B2p.key(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()));
    }

    private static final Pattern STEP = Pattern.compile("([A-Z_]+)\\(([^)]*)\\)");

    /** Steps written as in §11: MOVE(x,y,z) PUT(x,y,z[,STRUCT]) ATTACH(x,y,z,sx,sy,sz) LIFT_UP(..) LIFT_DOWN(..)
     *  RETURN(x,y,z,DROP|FLAT) BREAK(..) PLACE(..). */
    static List<B2p.Step> steps(String text) {
        List<B2p.Step> r = new ArrayList<>();
        Matcher m = STEP.matcher(text);
        while (m.find()) {
            String[] a = m.group(2).split(",");
            int x = Integer.parseInt(a[0].trim()), y = Integer.parseInt(a[1].trim()), z = Integer.parseInt(a[2].trim());
            int i = r.size();
            r.add(switch (m.group(1)) {
                case "MOVE" -> B2p.Step.move(i, x, y, z);
                case "PUT" -> B2p.Step.put(i, x, y, z, a.length > 3 && a[3].trim().equals("STRUCT") ? B2p.Role.STRUCT : B2p.Role.SCHEM);
                case "ATTACH" -> B2p.Step.attach(i, x, y, z, Integer.parseInt(a[3].trim()), Integer.parseInt(a[4].trim()), Integer.parseInt(a[5].trim()));
                case "LIFT_UP" -> B2p.Step.liftUp(i, x, y, z);
                case "LIFT_DOWN" -> B2p.Step.liftDown(i, x, y, z);
                case "RETURN" -> B2p.Step.ret(i, x, y, z, a[3].trim().equals("DROP"));
                case "BREAK" -> B2p.Step.brk(i, x, y, z);
                case "PLACE" -> B2p.Step.place(i, x, y, z);
                default -> throw new IllegalArgumentException(m.group(1));
            });
        }
        return r;
    }

    static B2p plan(B2p world, String steps) { return world.withSteps(steps(steps)); }

    // ---------------------------------------------------------------- §11 worked examples
    /** §11.1 Tower. */
    static B2p tower() {
        return plan(world(new int[] {0, 1, 0}, "2,1,2", "2,2,2", "2,3,2"), "MOVE(2,1,2) PUT(2,1,2) PUT(2,2,2) PUT(2,3,2)");
    }

    /** §11.2 Overhang (a contact lift, side-lift-1). */
    static B2p overhang() {
        return plan(world(new int[] {3, 1, 5}, "5,1,5", "5,2,5", "6,3,5"),
            "MOVE(5,1,5) PUT(5,1,5) PUT(5,2,5) LIFT_UP(5,3,5) PUT(6,3,5) LIFT_DOWN(5,3,5)");
    }

    static String[] courtyardCells(int courses, boolean inner) {
        List<String> c = new ArrayList<>();
        for (int z = 1; z <= 5; z++) for (int x = 1; x <= 5; x++) c.add(x + ",1," + z);
        for (int y = 2; y < 2 + courses; y++) for (int z = 1; z <= 5; z++) for (int x = 1; x <= 5; x++)
            if (x == 1 || x == 5 || z == 1 || z == 5) c.add(x + "," + y + "," + z);
        if (inner) c.add("3,2,3");
        return c.toArray(new String[0]);
    }
    /** The floor of §11.3 as a snake of edge-places, after a MOVE to (1,1,1). Ends with the feet on (5,2,5). */
    static String floorSnake() {
        StringBuilder b = new StringBuilder("MOVE(1,1,1)");
        for (int z = 1; z <= 5; z++) for (int i = 1; i <= 5; i++) { int x = z % 2 == 1 ? i : 6 - i; b.append(" PUT(").append(x).append(",1,").append(z).append(')'); }
        return b.toString();
    }
    /** One ring course at level y around 1..5 x 1..5, starting at (1,y,1) (a jump-place) going +x, then edge-places. */
    static String ring(int y) {
        int[][] order = new int[16][];
        int n = 0;
        for (int x = 1; x <= 5; x++) order[n++] = new int[] {x, 1};
        for (int z = 2; z <= 5; z++) order[n++] = new int[] {5, z};
        for (int x = 4; x >= 1; x--) order[n++] = new int[] {x, 5};
        for (int z = 4; z >= 2; z--) order[n++] = new int[] {1, z};
        StringBuilder b = new StringBuilder();
        for (int[] o : order) b.append(" PUT(").append(o[0]).append(',').append(y).append(',').append(o[1]).append(')');
        return b.toString();
    }
    /** §11.3 Courtyard with an inner block: floor, I, ring (signature F^25 I W^16). */
    static B2p courtyard() {
        return plan(world(new int[] {-1, 1, -1}, courtyardCells(1, true)), floorSnake() + " MOVE(3,2,3) PUT(3,2,3) MOVE(1,2,1)" + ring(2));
    }
    /** A courtyard with a 2-course ring (the T14 fixture): floor, statue, course 1, course 2 (from (1,3,2) back
     *  round to (1,3,3)). */
    static B2p courtyard2(boolean statueLast) {
        StringBuilder c2 = new StringBuilder();
        // course 2 starts on the feet left by course 1, (1,3,2), and runs the other way round
        int[][] order = {{1, 2}, {1, 1}, {2, 1}, {3, 1}, {4, 1}, {5, 1}, {5, 2}, {5, 3}, {5, 4}, {5, 5}, {4, 5}, {3, 5}, {2, 5}, {1, 5}, {1, 4}, {1, 3}};
        for (int[] o : order) c2.append(" PUT(").append(o[0]).append(",3,").append(o[1]).append(')');
        String statue = " MOVE(3,2,3) PUT(3,2,3)";
        String steps = floorSnake() + (statueLast ? " MOVE(1,2,1)" : statue + " MOVE(1,2,1)") + ring(2) + c2 + (statueLast ? statue : "");
        return plan(world(new int[] {-1, 1, -1}, courtyardCells(2, true)), steps);
    }

    /** §11.4 Two towers on a shared base (deferral and a RETURN). */
    static B2p twoTowers() {
        return plan(world(new int[] {0, 1, 1}, "1,1,1", "2,1,1", "3,1,1", "1,2,1", "1,3,1", "3,2,1", "3,3,1"),
            "MOVE(1,1,1) PUT(1,1,1) PUT(2,1,1) PUT(3,1,1) PUT(3,2,1) MOVE(1,2,1) PUT(1,2,1) PUT(1,3,1) RETURN(3,3,1,DROP) PUT(3,3,1)");
    }

    /** §11.5 Torch on a wall (E-1). */
    static B2p wallTorch() {
        return plan(world(new int[] {0, 1, 0}, "1,1,1", "2,1,1", "3,1,1", "1,2,1", "2,2,1", "3,2,1", "1,3,1", "2,3,1", "3,3,1", "2,2,2>2,2,1"),
            "MOVE(1,1,1) PUT(1,1,1) PUT(2,1,1) PUT(3,1,1) PUT(3,2,1) PUT(2,2,1) ATTACH(2,2,2,2,2,1) PUT(1,2,1) PUT(1,3,1) PUT(2,3,1) PUT(3,3,1)");
    }

    /** §11.6 Floating ledge (E-3 structural cells). */
    static B2p ledge() {
        return plan(world(new int[] {-1, 1, 0}, "0,1,0", "1,1,0", "2,1,0", "3,1,0", "4,1,0", "3,4,0", "4,4,0", "3,2,0,S", "3,3,0,S"),
            "MOVE(0,1,0) PUT(0,1,0) PUT(1,1,0) PUT(2,1,0) PUT(3,1,0) PUT(4,1,0) MOVE(3,2,0) PUT(3,2,0,STRUCT) PUT(3,3,0,STRUCT) PUT(3,4,0) PUT(4,4,0)");
    }

    /** §11.7(a) Corner-only piece, E-2 + E-3 plan. */
    static B2p cornerPiece() {
        return plan(world(new int[] {-1, 1, 0}, "0,1,0", "1,1,0", "2,1,0", "3,2,1", "3,1,1,S"),
            "MOVE(0,1,0) PUT(0,1,0) PUT(1,1,0) PUT(2,1,0) MOVE(3,1,1) PUT(3,1,1,STRUCT) PUT(3,2,1)");
    }

    // ---------------------------------------------------------------- fixtures
    /** §11.2 with a MOVE back onto B's top at the end (T3, T4, T7). */
    static B2p overhangMove() {
        return plan(world(new int[] {3, 1, 5}, "5,1,5", "5,2,5", "6,3,5"),
            "MOVE(5,1,5) PUT(5,1,5) PUT(5,2,5) LIFT_UP(5,3,5) PUT(6,3,5) LIFT_DOWN(5,3,5) MOVE(5,3,5)");
    }
    /** S16 gap: a cell over a one-cell air gap, an under-lift. */
    static B2p gap() {
        return plan(world(new int[] {0, 1, 2}, "2,1,2", "2,3,2"), "MOVE(2,1,2) PUT(2,1,2) LIFT_UP(2,2,2) PUT(2,3,2) LIFT_DOWN(2,2,2)");
    }
    /** A cell two over a gap jump-placed from a 2-cell column under it: the base cannot be reached afterwards (T9). */
    static B2p gap2() {
        return plan(world(new int[] {0, 1, 2}, "2,1,2", "2,4,2"),
            "MOVE(2,1,2) PUT(2,1,2) LIFT_UP(2,2,2) LIFT_UP(2,3,2) PUT(2,4,2) LIFT_DOWN(2,3,2) LIFT_DOWN(2,2,2)");
    }
    /** S18-like: a lone cell at y = 2 served by a side-lift-2. */
    static B2p diag() {
        return plan(world(new int[] {1, 1, 2}, "3,2,2"), "MOVE(2,1,2) LIFT_UP(2,1,2) LIFT_UP(2,2,2) PUT(3,2,2) LIFT_DOWN(2,2,2) LIFT_DOWN(2,1,2)");
    }
    /** A comb: base x 1..5, towers at x 1 (3 tall), 3 and 5 (1 tall); a RETURN down from the tall tower (T17). */
    static final String[] COMB = {"1,1,1", "2,1,1", "3,1,1", "4,1,1", "5,1,1", "1,2,1", "1,3,1", "1,4,1", "3,2,1", "5,2,1"};
    static B2p comb() {
        return plan(world(new int[] {0, 1, 1}, COMB),
            "MOVE(1,1,1) PUT(1,1,1) PUT(2,1,1) PUT(3,1,1) PUT(4,1,1) PUT(5,1,1) MOVE(1,2,1) PUT(1,2,1) PUT(1,3,1) PUT(1,4,1) "
            + "RETURN(3,2,1,FLAT) PUT(3,2,1) MOVE(5,2,1) PUT(5,2,1)");
    }
    /** An overhang slice of three cells C, D, E at level 3 beside post A/B, with a floor cell G under E (T8). */
    static final String[] ARM = {"5,1,5", "5,2,5", "6,3,5", "7,3,5", "8,3,5", "8,1,5"};
    static final String ARM_HEAD = "MOVE(8,1,5) PUT(8,1,5) MOVE(5,1,5) PUT(5,1,5) PUT(5,2,5) LIFT_UP(5,3,5) PUT(6,3,5) LIFT_DOWN(5,3,5) PUT(7,3,5) ";
    static B2p arm() { return plan(world(new int[] {3, 1, 5}, ARM), ARM_HEAD + "PUT(8,3,5)"); }
    /** Two ground cells of one slice, each jump-placed after its own MOVE (C2). */
    static B2p row2(boolean swapped) {
        return plan(world(new int[] {0, 1, 1}, "1,1,1", "2,1,1"),
            swapped ? "MOVE(2,1,1) PUT(2,1,1) MOVE(1,1,1) PUT(1,1,1)" : "MOVE(1,1,1) PUT(1,1,1) MOVE(2,1,1) PUT(2,1,1)");
    }

    /** The order signature of §9.5 with one letter per cell given by the namer: PUT/ATTACH letter, '.' per LIFT_UP,
     *  '-' per RETURN. */
    static String signature(B2p t, java.util.function.Function<B2p.Step, Character> name) {
        StringBuilder b = new StringBuilder();
        for (B2p.Step s : t.steps) switch (s.kind) {
            case PUT, ATTACH -> b.append(name.apply(s));
            case LIFT_UP -> b.append('.');
            case RETURN -> b.append('-');
            default -> { }
        }
        return b.toString();
    }
}
