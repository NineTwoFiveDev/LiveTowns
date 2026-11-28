package dev.ninetwofive.livetowns.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class BlockBudgetTest {

    @Test
    void enforcesServerAndRegionCapsPerWindow() throws Exception {
        AtomicLong window = new AtomicLong(1);
        BlockBudget budget = new BlockBudget(window::get);
        assertEquals(30, budget.acquire(30, 100, 40));
        assertEquals(10, budget.acquire(30, 100, 40), "region cap");

        int[] other = new int[1];
        Thread thread = new Thread(() -> other[0] = budget.acquire(100, 100, 100));
        thread.start();
        thread.join();
        assertEquals(60, other[0], "server cap shared across threads");

        budget.release(5);
        assertEquals(5, budget.acquire(10, 100, 100), "released placements return to the pool");

        window.set(2);
        assertEquals(40, budget.acquire(50, 100, 40), "new window resets both counters");
        assertEquals(0, budget.acquire(0, 100, 40));
    }
}
