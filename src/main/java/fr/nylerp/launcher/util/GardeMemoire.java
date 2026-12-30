package fr.nylerp.launcher.util;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryNotificationInfo;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.management.NotificationEmitter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le filet de la mémoire. Un launcher resté ouvert des heures ne doit jamais se figer : si, APRÈS un ménage complet, la mémoire reste presque
 * pleine, on l'écrit dans le journal et l'on allège ce qui n'est que décor, une fois pour la session. (Jusqu'à la 1.1.22, la vitrine des mécènes
 * gardait ses anciennes planches et remplissait la mémoire en quelques heures.)
 */
public final class GardeMemoire {
    private static final Logger LOG = LoggerFactory.getLogger(GardeMemoire.class);
    private static final double SEUIL = 0.80;

    private GardeMemoire() {}

    /** {@code alleger} est appelé au plus une fois, depuis un fil de la machine Java. */
    public static void surveiller(Runnable alleger) {
        try {
            AtomicBoolean fait = new AtomicBoolean();
            boolean pose = false;
            for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) {
                if (p.getType() != MemoryType.HEAP || !p.isCollectionUsageThresholdSupported() || p.getUsage().getMax() <= 0) continue;
                p.setCollectionUsageThreshold((long) (p.getUsage().getMax() * SEUIL));
                pose = true;
            }
            if (!pose) return;
            ((NotificationEmitter) ManagementFactory.getMemoryMXBean()).addNotificationListener((n, x) -> {
                if (!MemoryNotificationInfo.MEMORY_COLLECTION_THRESHOLD_EXCEEDED.equals(n.getType()) || !fait.compareAndSet(false, true)) return;
                Runtime r = Runtime.getRuntime();
                LOG.warn("Mémoire presque pleine ({} Mo sur {}) : le décor animé s'éteint pour cette session", (r.totalMemory() - r.freeMemory()) >> 20, r.maxMemory() >> 20);
                alleger.run();
            }, null, null);
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Garde de la mémoire non posée : {}", e.toString());
        }
    }
}
