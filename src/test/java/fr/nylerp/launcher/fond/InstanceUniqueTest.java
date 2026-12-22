package fr.nylerp.launcher.fond;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Un second lancement réveille le premier et s'arrête ; jamais de blocage si le premier est mort ou muet. */
@Timeout(30)
class InstanceUniqueTest {

    @Test
    void le_second_lancement_relaie_son_message(@TempDir Path dir) throws Exception {
        BlockingQueue<String> recus = new ArrayBlockingQueue<>(4);
        InstanceUnique premier = new InstanceUnique(dir);
        assertEquals(InstanceUnique.Resultat.PREMIERE, premier.acquerir("OUVRIR", recus::add));
        try {
            InstanceUnique second = new InstanceUnique(dir);
            assertEquals(InstanceUnique.Resultat.RELAYEE, second.acquerir("OUVRIR pokenyle", m -> fail("le second n'écoute pas")));
            assertEquals("OUVRIR pokenyle", recus.poll(5, TimeUnit.SECONDS));
            InstanceUnique troisieme = new InstanceUnique(dir);
            assertEquals(InstanceUnique.Resultat.RELAYEE, troisieme.acquerir("FOND", m -> { }));
            assertEquals("FOND", recus.poll(5, TimeUnit.SECONDS));
        } finally {
            premier.fermer();
        }
        InstanceUnique apres = new InstanceUnique(dir);
        assertEquals(InstanceUnique.Resultat.PREMIERE, apres.acquerir("OUVRIR", m -> { }), "verrou libéré à la fermeture");
        apres.fermer();
    }

    @Test
    void un_fichier_de_port_perime_ne_bloque_pas(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("instance.port"), "1 0123456789abcdef");
        InstanceUnique i = new InstanceUnique(dir);
        assertEquals(InstanceUnique.Resultat.PREMIERE, i.acquerir("OUVRIR", m -> { }), "personne ne tient le verrou");
        i.fermer();
    }

    @Test
    void premier_muet_le_second_demarre_sans_garde(@TempDir Path dir) throws Exception {
        InstanceUnique premier = new InstanceUnique(dir);
        assertEquals(InstanceUnique.Resultat.PREMIERE, premier.acquerir("OUVRIR", m -> { }));
        try {
            // Simule un premier figé : port qui ne répond plus.
            Files.writeString(dir.resolve("instance.port"), "1 jeton");
            InstanceUnique second = new InstanceUnique(dir);
            assertEquals(InstanceUnique.Resultat.SANS_GARDE, second.acquerir("OUVRIR", m -> { }));
        } finally {
            premier.fermer();
        }
    }

    @Test
    void un_message_sans_le_jeton_est_ignore(@TempDir Path dir) throws Exception {
        BlockingQueue<String> recus = new ArrayBlockingQueue<>(4);
        InstanceUnique premier = new InstanceUnique(dir);
        premier.acquerir("OUVRIR", recus::add);
        try {
            int port = Integer.parseInt(Files.readString(dir.resolve("instance.port")).split(" ")[0]);
            try (java.net.Socket s = new java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port)) {
                s.getOutputStream().write("mauvais OUVRIR\n".getBytes());
                s.getOutputStream().flush();
            }
            assertNull(recus.poll(1, TimeUnit.SECONDS));
        } finally {
            premier.fermer();
        }
    }

    // ── Passage de relais entre deux versions ───────────────────────────────────────────────────

    /** Un launcher en place, comme {@code Fond} : à « CEDER », il ferme. */
    private static InstanceUnique enPlace(Path dir, String version, boolean libre, BlockingQueue<String> recus) {
        InstanceUnique[] i = new InstanceUnique[1];
        i[0] = new InstanceUnique(dir, version, m -> libre);
        assertEquals(InstanceUnique.Resultat.PREMIERE, i[0].acquerir("OUVRIR", m -> {
            recus.add(m);
            if (m.startsWith(InstanceUnique.CEDER)) i[0].fermer();
        }));
        return i[0];
    }

    @Test
    void une_version_plus_recente_prend_la_place(@TempDir Path dir) throws Exception {
        BlockingQueue<String> recus = new ArrayBlockingQueue<>(4), recusApres = new ArrayBlockingQueue<>(4);
        InstanceUnique ancien = enPlace(dir, "1.1.16", true, recus);
        InstanceUnique nouveau = new InstanceUnique(dir, "1.1.17", m -> true);
        try {
            assertEquals(InstanceUnique.Resultat.PREMIERE, nouveau.acquerir("OUVRIR", recusApres::add));
            assertEquals("CEDER OUVRIR", recus.poll(5, TimeUnit.SECONDS));
            assertTrue(recus.isEmpty(), "l'ancienne ne rouvre pas sa fenêtre");
            // le lancement suivant parle bien à la nouvelle
            assertEquals(InstanceUnique.Resultat.RELAYEE, new InstanceUnique(dir, "1.1.17", m -> true).acquerir("OUVRIR pokenyle", m -> { }));
            assertEquals("OUVRIR pokenyle", recusApres.poll(5, TimeUnit.SECONDS));
        } finally {
            nouveau.fermer();
            ancien.fermer();
        }
    }

    @Test
    void ni_la_meme_version_ni_une_plus_ancienne_ne_prend_la_place(@TempDir Path dir) throws Exception {
        BlockingQueue<String> recus = new ArrayBlockingQueue<>(4);
        InstanceUnique premier = enPlace(dir, "1.1.16", true, recus);
        try {
            for (String v : new String[]{"1.1.16", "1.1.9", ""}) {
                assertEquals(InstanceUnique.Resultat.RELAYEE, new InstanceUnique(dir, v, m -> true).acquerir("OUVRIR", m -> { }), v);
                assertEquals("OUVRIR", recus.poll(5, TimeUnit.SECONDS), v);
            }
        } finally {
            premier.fermer();
        }
    }

    @Test
    void un_launcher_occupe_garde_sa_place(@TempDir Path dir) throws Exception {
        BlockingQueue<String> recus = new ArrayBlockingQueue<>(4);
        InstanceUnique premier = enPlace(dir, "1.1.16", false, recus);
        try {
            assertEquals(InstanceUnique.Resultat.RELAYEE, new InstanceUnique(dir, "1.1.17", m -> true).acquerir("OUVRIR", m -> { }));
            assertEquals("OUVRIR", recus.poll(5, TimeUnit.SECONDS), "refus, puis le message ordinaire : la fenêtre en place se montre");
        } finally {
            premier.fermer();
        }
    }

    @Test
    void un_launcher_trop_ancien_pour_repondre_n_est_jamais_ferme_depuis_un_java_nu(@TempDir Path dir) throws Exception {
        BlockingQueue<String> recus = new ArrayBlockingQueue<>(4);
        InstanceUnique premier = enPlace(dir, "1.1.14", true, recus);
        try {
            for (String contenu : new String[]{"1 9.9.9", "illisible", ""}) {      // fichier d'un autre démarrage, abîmé, vide
                Files.writeString(dir.resolve("instance.version"), contenu);
                assertEquals(InstanceUnique.Resultat.RELAYEE, new InstanceUnique(dir, "1.1.16", m -> true).acquerir("OUVRIR", m -> { }), contenu);
                assertEquals("OUVRIR", recus.poll(5, TimeUnit.SECONDS), contenu);
            }
        } finally {
            premier.fermer();
        }
    }

    @Test
    void comparaison_des_versions() {
        assertTrue(Relais.plusRecente("1.1.16", "1.1.9"));
        assertTrue(Relais.plusRecente("1.2", "1.1.99"));
        assertFalse(Relais.plusRecente("1.1.16", "1.1.16"));
        assertFalse(Relais.plusRecente("1.1.16", "1.1.16.0"));
        assertFalse(Relais.plusRecente("1.1.14", "1.1.16"));
        assertFalse(Relais.plusRecente("abc", "1.1.16"));
        assertFalse(Relais.plusRecente("1.1.17", null));
    }
}
