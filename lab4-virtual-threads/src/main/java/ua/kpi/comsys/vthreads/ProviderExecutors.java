package ua.kpi.comsys.vthreads;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

final class ProviderExecutors {
    private ProviderExecutors() {}

    static void close(ExecutorService executor) {
        executor.shutdown();
        boolean interrupted = false;
        try {
            while (!executor.isTerminated()) {
                try {
                    executor.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
                } catch (InterruptedException failure) {
                    // Let queued provider calls settle the futures their callers are awaiting.
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
