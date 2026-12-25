// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.atomic.AtomicInteger;

/** Runs numbered tasks on several threads: the calling one, and others from the common pool of the JVM. Tasks are handed
 * out one at a time, so that uneven ones balance themselves. */
final class Workers {
    /** A numbered task. The worker, 0 ... count - 1, tells which working memory to use. */
    @FunctionalInterface
    interface Task { void run(int number, int worker); }

    /** Number of threads. */
    final int count;

    Workers(int count) { this.count = count; }

    void run(int tasks, Task task) {
        AtomicInteger next = new AtomicInteger();
        List<ForkJoinTask<?>> others = new ArrayList<>();
        for (int w = 1; w < Math.min(count, tasks); w++) {
            int worker = w;
            others.add(ForkJoinPool.commonPool().submit(() -> work(tasks, task, next, worker)));
        }
        try {
            work(tasks, task, next, 0);
        } finally {
            next.set(tasks);
            for (ForkJoinTask<?> other : others) other.quietlyJoin();
        }
        for (ForkJoinTask<?> other : others) other.join();    // passes on what they threw
    }

    private static void work(int tasks, Task task, AtomicInteger next, int worker) {
        for (int t; (t = next.getAndIncrement()) < tasks;) task.run(t, worker);
    }
}
