package net.conczin.mca;

import net.conczin.mca.server.AsyncStructureLocator;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class StructureLocatorLifecycleTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void replacementServerOwnsItsLocatorWhilePreviousWorkerDrains() throws Exception {
        assertTrue(MCA.getServer().isEmpty());
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        MinecraftServer second = serverOn(Thread.currentThread());
        MinecraftServer third = serverOn(Thread.currentThread());
        UUID owner = UUID.randomUUID();

        try (ExecutorService firstThread = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory())) {
            MinecraftServer first = firstThread.submit(() -> serverOn(Thread.currentThread())).get(5, TimeUnit.SECONDS);
            AsyncStructureLocator firstLocator = firstThread.submit(() -> {
                MCA.startServer(first);
                return MCA.getStructureLocator();
            }).get(5, TimeUnit.SECONDS);
            ExecutorService worker = workerOf(firstLocator);
            try {
                worker.submit(() -> waitThroughInterrupt(running, release));
                assertTrue(running.await(5, TimeUnit.SECONDS), "The old executor must have in-flight work");
                firstThread.submit(() -> MCA.stopServer(first)).get(5, TimeUnit.SECONDS);
                assertFalse(worker.isTerminated(), "Model the timeout by holding the old worker past STOPPING");

                MCA.startServer(second);
                AsyncStructureLocator secondLocator = MCA.getStructureLocator();
                assertNotSame(firstLocator, secondLocator, "STARTING must not expose the stopped server's locator");
                assertDoesNotThrow(secondLocator::cancelAll);
                assertDoesNotThrow(() -> secondLocator.cancel(owner));
                // No world was made: a transitional lookup must return before accessing it.
                assertTrue(secondLocator.locate(owner, null, null, null, 0).isCancelled());
                MCA.stopServer(second);
                MCA.finishServerStop(second);

                MCA.startServer(third);
                AsyncStructureLocator thirdLocator = MCA.getStructureLocator();
                assertNotSame(secondLocator, thirdLocator);
                assertDoesNotThrow(() -> thirdLocator.cancel(owner));
                assertTrue(thirdLocator.locate(owner, null, null, null, 0).isCancelled(),
                        "A server that stops while blocked must not drop the earlier shutdown guard");

                release.countDown();
                assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
                assertSame(thirdLocator, MCA.getStructureLocator(),
                        "Draining the old worker must not replace the live server's locator");
            } finally {
                release.countDown();
                MinecraftServer current = MCA.getServer().orElse(null);
                if (current == first) {
                    firstThread.submit(() -> MCA.stopServer(first)).get(5, TimeUnit.SECONDS);
                }
                if (worker.isShutdown()) {
                    assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
                }
                if (current == second || current == third) {
                    // On the old implementation this refreshes its stale locator after drain.
                    MCA.getStructureLocator();
                    MCA.finishServerStop(current);
                }
                firstThread.submit(() -> MCA.finishServerStop(first)).get(5, TimeUnit.SECONDS);
            }
        }
        assertTrue(MCA.getServer().isEmpty());
    }

    private static void waitThroughInterrupt(CountDownLatch running, CountDownLatch release) {
        running.countDown();
        while (true) {
            try {
                release.await();
                return;
            } catch (InterruptedException ignored) {
                // Model work that has not returned yet after shutdownNow interrupts it.
            }
        }
    }

    private static MinecraftServer serverOn(Thread thread) throws ReflectiveOperationException {
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var unsafe = (Unsafe) unsafeField.get(null);
        MinecraftServer server = (MinecraftServer) unsafe.allocateInstance(DedicatedServer.class);
        Field threadField = MinecraftServer.class.getDeclaredField("serverThread");
        threadField.setAccessible(true);
        threadField.set(server, thread);
        return server;
    }

    private static ExecutorService workerOf(AsyncStructureLocator locator) throws ReflectiveOperationException {
        Field executorField = AsyncStructureLocator.class.getDeclaredField("executor");
        executorField.setAccessible(true);
        return (ExecutorService) executorField.get(locator);
    }
}
