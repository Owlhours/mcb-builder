package mcb.env;

/**
 * (timer, MCB_TIMER) How many ticks a timer client sends per server tick: a model of a client-side timer module, which runs
 * the client's tick loop faster than 20 per second. Each client tick moves the player once, looks once and sends at most
 * one click; the server and the world (mobs, day/night, block ticks) still tick 20 times a second.
 *
 * Deterministic, no wall clock: virtual time is counted in server ticks. The rate chosen at the start of a client tick
 * (multiplier m &gt;= 1) sets the time to the next client tick, 1/m of a server tick; a server tick runs between two client
 * ticks whenever the virtual time passes a whole tick. So at most one server tick follows a client tick.
 *
 * Specs (env MCB_TIMER):
 * <ul>
 * <li>unset, "", "0", "off": no timer (the caller keeps its old code path; {@link #parse} returns null);</li>
 * <li>{@code const:<m>}: a fixed multiplier ({@code const:1} = the timer code path at normal speed);</li>
 * <li>{@code customv2[:key=value,...]}: the burst/recharge behaviour of Meteor+ timer+ in mode "Custom v2", as observed in
 *     its bytecode (meteor-plus 26.2_1.0.9.5, read with javap 12-10; behaviour described, no code copied):
 *     <ul>
 *     <li>each client tick, before it runs: if a recharge is pending, count it down and run at the recharge multiplier;
 *         else, if the boost has run more than {@code delay} counted ticks, start a recharge of {@code recharge} ticks
 *         and run this one tick at 1.0; else, if the player moves (or {@code onlymove=0}), count a boost tick and run
 *         at {@code mult} on the ground or {@code air} in the air; else (standing still, {@code onlymove=1}) run at the
 *         recharge multiplier without counting. A full cycle on the ground: delay+1 boost ticks, one tick at 1.0,
 *         {@code recharge} ticks at the recharge multiplier.</li>
 *     <li>adaptive multiplier ({@code adapt=<max>/<step>/<ramp ms>}, or {@code adapt=off}): the ground multiplier starts at
 *         {@code mult}; time while the player is alive and moving is counted (at most 250 ms per tick); at the start of a
 *         cycle, after {@code ramp} ms counted, it goes up by {@code step} (capped at max, never below mult) and the
 *         count restarts. The module backs off on server position corrections; the harness never corrects a position,
 *         so here it only ramps up.</li>
 *     </ul>
 *     Keys and defaults (owner's 9b9t settings 12-10 where known, else the jar's defaults): {@code mult=12}, {@code air=2}
 *     (jar default; not in the owner's saved config, so the default applies), {@code delay=6} (the adaptive "test delay"), {@code recharge=1.43x2},
 *     {@code onlymove=1} (jar default), {@code adapt=off} (owner 12-10: "leave adaptive mode off"; the owner's adaptive
 *     settings were 18.1/0.2/1000), {@code rod=0} (recharge-on-disable, jar default: switching the module off and on keeps
 *     the boost/recharge counters).</li>
 * </ul>
 */
public final class TimerPlan {
    public final String spec;
    private final boolean custom;
    // const
    private final double constMult;
    // customv2 settings
    private final double groundBase, air, rechargeMult, adaptMax, adaptStep;
    private final int delay, rechargeDelay;
    private final boolean onlyInMove, adaptive, rechargeOnDisable;
    private boolean wasOn = true;
    private final double rampMs;
    // customv2 state
    private int working, recharge;
    private double ground;            // current ground multiplier (adaptive)
    private double counted;           // ms of eligible time counted toward the next ramp step
    private double lastMs;
    private boolean wasEligible;
    // clock
    private double vtime;             // virtual time in server ticks
    private long serverTicks, clientTicks;
    private double lastMult = 1;

    private TimerPlan(String spec, double constMult) {
        this.spec = spec; this.custom = false; this.constMult = constMult; this.rechargeOnDisable = false;
        groundBase = air = rechargeMult = adaptMax = adaptStep = rampMs = 0; delay = rechargeDelay = 0; onlyInMove = adaptive = false;
        if (!(constMult >= 1.0) || Double.isInfinite(constMult)) throw new IllegalArgumentException("MCB_TIMER: multiplier must be >= 1: " + spec);
    }

    private TimerPlan(String spec, double mult, double air, int delay, double rechargeMult, int rechargeDelay, boolean onlyInMove,
                      boolean adaptive, double adaptMax, double adaptStep, double rampMs, boolean rechargeOnDisable) {
        this.spec = spec; this.custom = true; this.constMult = 0; this.rechargeOnDisable = rechargeOnDisable;
        this.groundBase = mult; this.air = air; this.delay = delay; this.rechargeMult = rechargeMult; this.rechargeDelay = rechargeDelay;
        this.onlyInMove = onlyInMove; this.adaptive = adaptive; this.adaptMax = Math.max(adaptMax, mult); this.adaptStep = adaptStep; this.rampMs = rampMs;
        for (double m : new double[] {mult, air, rechargeMult}) if (!(m >= 1.0) || Double.isInfinite(m)) throw new IllegalArgumentException("MCB_TIMER: multipliers must be >= 1: " + spec);
        if (delay < 0 || rechargeDelay < 0) throw new IllegalArgumentException("MCB_TIMER: delays must be >= 0: " + spec);
        if (adaptive && (!(adaptStep > 0) || !(rampMs > 0))) throw new IllegalArgumentException("MCB_TIMER: adapt needs step > 0 and ramp > 0: " + spec);
        this.ground = mult;
    }

    /** The plan for a spec, or null for "no timer". */
    public static TimerPlan parse(String s) {
        if (s == null) return null;
        s = s.trim();
        if (s.isEmpty() || s.equals("0") || s.equalsIgnoreCase("off")) return null;
        String name = s, args = "";
        int c = s.indexOf(':');
        if (c >= 0) { name = s.substring(0, c); args = s.substring(c + 1); }
        switch (name.toLowerCase()) {
            case "const": return new TimerPlan(s, Double.parseDouble(args));
            case "customv2": {
                double mult = 12.0, air = 2.0, rm = 1.43, max = 18.1, step = 0.2, ramp = 1000;
                int delay = 6, rd = 2;
                boolean onlyMove = true, adapt = false, rod = false;
                for (String kv : args.split(",")) {
                    kv = kv.trim();
                    if (kv.isEmpty()) continue;
                    int e = kv.indexOf('=');
                    if (e < 0) throw new IllegalArgumentException("MCB_TIMER: expected key=value: " + kv);
                    String k = kv.substring(0, e).trim(), v = kv.substring(e + 1).trim();
                    switch (k) {
                        case "mult": mult = Double.parseDouble(v); break;
                        case "air": air = Double.parseDouble(v); break;
                        case "delay": delay = Integer.parseInt(v); break;
                        case "recharge": {
                            int x = v.indexOf('x');
                            if (x < 0) throw new IllegalArgumentException("MCB_TIMER: recharge=<mult>x<ticks>: " + v);
                            rm = Double.parseDouble(v.substring(0, x)); rd = Integer.parseInt(v.substring(x + 1));
                            break;
                        }
                        case "onlymove": onlyMove = !v.equals("0"); break;
                        case "rod": rod = !v.equals("0"); break;
                        case "adapt": {
                            if (v.equals("off")) { adapt = false; break; }
                            String[] p = v.split("/");
                            if (p.length != 3) throw new IllegalArgumentException("MCB_TIMER: adapt=<max>/<step>/<ramp ms> or off: " + v);
                            adapt = true; max = Double.parseDouble(p[0]); step = Double.parseDouble(p[1]); ramp = Double.parseDouble(p[2]);
                            break;
                        }
                        default: throw new IllegalArgumentException("MCB_TIMER: unknown key " + k);
                    }
                }
                return new TimerPlan(s, mult, air, delay, rm, rd, onlyMove, adapt, max, step, ramp, rod);
            }
            default: throw new IllegalArgumentException("MCB_TIMER: unknown timer " + s);
        }
    }

    /**
     * Counts one client tick, given the state as the tick begins: the module on (the bot's gate, e.g. travelling only),
     * a movement key held, on the ground, alive.
     * True if a server tick follows it; the caller then runs exactly one server tick before the next client tick.
     */
    public boolean clientTick(boolean on, boolean moving, boolean onGround, boolean alive) {
        double m;
        if (!on) {
            // module off: normal speed; the boost/recharge counters are reset only with recharge-on-disable, and the adaptive
            // state starts again on the next activation. The module stays subscribed to ticks while off (jar), so a pending
            // recharge still counts down and an overdue boost run still turns into a recharge, both at 1.0; no boost counting.
            if (wasOn && custom) { if (rechargeOnDisable) { working = 0; recharge = 0; } ground = groundBase; counted = 0; wasEligible = false; }
            if (custom) { if (recharge > 0) recharge--; else if (working > delay) { recharge = rechargeDelay; working = 0; } }
            m = 1.0;
        } else m = custom ? customRate(moving, onGround, alive) : constMult;
        wasOn = on;
        lastMult = m;
        long before = (long) Math.floor(vtime + 1e-9);
        vtime += 1.0 / m;
        clientTicks++;
        boolean server = (long) Math.floor(vtime + 1e-9) > before;
        if (server) { serverTicks++; if (vtime < serverTicks) vtime = serverTicks; }
        return server;
    }

    private double customRate(boolean moving, boolean onGround, boolean alive) {
        boolean active = !onlyInMove || moving;
        if (adaptive) {
            double now = nowMs();
            boolean eligible = alive && active;
            if (eligible && wasEligible) counted += Math.min(now - lastMs, 250.0);
            lastMs = now; wasEligible = eligible;
            if (eligible && working == 0 && recharge == 0 && counted >= rampMs) {
                ground = Math.rint(Math.min(adaptMax, ground + adaptStep) * 1e6) / 1e6;
                counted = 0;
            }
        }
        if (recharge > 0) { recharge--; return rechargeMult; }
        if (working > delay) { recharge = rechargeDelay; working = 0; return 1.0; }
        if (active) { working++; return onGround ? ground : air; }
        return rechargeMult;
    }

    /**
     * The player left the game for n server ticks (a log-off): the module's own reset on leaving a game (boost and recharge
     * counters to 0, adaptive state from the start, as observed in the jar), and the clock moves on by the time offline.
     */
    public void gameLeft(long n) {
        working = 0; recharge = 0; ground = groundBase; counted = 0; wasEligible = false;
        vtime = Math.floor(vtime + 1e-9) + n; serverTicks += n;
    }

    /** Virtual wall time in ms since the start (server ticks x 50): the clock the client mod's break pacing reads. */
    public double nowMs() { return vtime * 50.0; }
    /** The multiplier of the last client tick. */
    public double lastMultiplier() { return lastMult; }
    /** The current ground boost multiplier (customv2; changes with adaptive tuning). */
    public double groundMultiplier() { return custom ? ground : constMult; }
    public long serverTicks() { return serverTicks; }
    public long clientTicks() { return clientTicks; }

    @Override public String toString() { return spec; }
}
