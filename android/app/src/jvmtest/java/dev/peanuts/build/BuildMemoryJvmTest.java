// PEANUTS: BuildMemory's device-class plan, including the 4 GB low-memory target.
package dev.peanuts.build;

public final class BuildMemoryJvmTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        BuildMemory.Plan four = BuildMemory.plan(4096, 3000, 0, 4);
        check(four.workers == 1 && four.xlate == 1, "4 GB devices must use one worker and one translator call");
        BuildMemory.Plan fourLow = BuildMemory.plan(4096, 1200, 0, 4);
        check(fourLow.workers == 1 && fourLow.xlate == 1, "low available RAM keeps the 4 GB plan serial");
        BuildMemory.Plan eight = BuildMemory.plan(8192, 5000, 0, 4);
        check(eight.workers == 2 && eight.xlate == 2, "8 GB control plan");
        BuildMemory.Plan killed = BuildMemory.plan(4096, 3000, 1, 4);
        check(killed.workers == 1 && killed.xlate == 1, "prior process kill never raises the 4 GB plan");
        check("1".equals(BuildMemory.cap("4", four.workers)), "env.txt cannot raise 4 GB split/rewrite workers");
        check("1".equals(BuildMemory.cap("4", four.xlate)), "env.txt cannot raise 4 GB translator concurrency");
        check("not-a-number".equals(BuildMemory.cap("not-a-number", four.workers)), "non-numeric diagnostic values are preserved");
        System.out.println("ok");
    }
}
