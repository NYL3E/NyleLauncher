package fr.nylerp.launcher.fond;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Un seul launcher par session et par canal.
 *
 * <p>Le premier processus verrouille {@code instance.lock} (verrou du système, libéré même si le
 * processus est tué) et écoute sur {@code 127.0.0.1:<port libre>} ; le port et un jeton aléatoire
 * sont écrits dans {@code instance.port}. Un second lancement (double-clic, démarrage automatique
 * en double) trouve le verrou pris, envoie son message au premier, qui réveille sa fenêtre, puis
 * s'arrête sans jamais ouvrir d'interface.
 *
 * <p>Exception : un second lancement PLUS RÉCENT que le premier prend sa place (voir {@link Relais}). Il la lui demande
 * par {@code CEDER} ; le premier refuse s'il a quelque chose en cours. La version en place est écrite dans
 * {@code instance.version}, à côté du port ; les launchers 1.1.15 et antérieurs ne l'écrivent pas.
 *
 * <p>Si le premier ne répond pas (processus figé), le second démarre quand même, sans garde : un
 * launcher en double vaut mieux qu'un launcher qui refuse de s'ouvrir.
 */
final class InstanceUnique {

    private static final Logger LOG = LoggerFactory.getLogger(InstanceUnique.class);
    private static final int DELAI_MS = 2500;
    /** Le temps laissé au premier pour rendre le verrou après avoir accepté de céder. */
    private static final int DELAI_RELAIS_MS = 12_000;
    static final String CEDER = "CEDER";

    enum Resultat {
        /** Ce processus est le launcher de la session ; il reçoit les messages des suivants. */
        PREMIERE,
        /** Un launcher tournait déjà et a reçu le message : ce processus doit s'arrêter. */
        RELAYEE,
        /** Impossible de trancher : on démarre normalement, sans garde. */
        SANS_GARDE
    }

    private final Path dossier;
    private final String version;
    private final Predicate<String> accepteDeCeder;
    private FileChannel canal;
    private FileLock verrou;
    private volatile ServerSocket serveur;
    private Resultat resultat = Resultat.SANS_GARDE;

    InstanceUnique(Path dossier) { this(dossier, "", m -> false); }

    /**
     * @param version        celle de ce processus
     * @param accepteDeCeder ce launcher peut-il s'arrêter maintenant au profit d'un plus récent ? Reçoit le message de
     *                       l'autre (« OUVRIR », « FOND »…). S'il accepte, le récepteur reçoit {@link #CEDER} et doit fermer.
     */
    InstanceUnique(Path dossier, String version, Predicate<String> accepteDeCeder) {
        this.dossier = dossier;
        this.version = version;
        this.accepteDeCeder = accepteDeCeder;
    }

    Resultat resultat() { return resultat; }

    /**
     * @param message   ce que ce lancement veut dire au premier (« OUVRIR », « FOND »…)
     * @param recepteur appelé sur un fil réseau pour chaque message reçu, si on est le premier
     */
    Resultat acquerir(String message, Consumer<String> recepteur) {
        Path lock = dossier.resolve("instance.lock");
        Path port = dossier.resolve("instance.port");
        try {
            Files.createDirectories(dossier);
            if (verrouiller(lock) || prendreLaPlace(lock, port, message)) {
                ecouter(port, recepteur);
                return resultat = Resultat.PREMIERE;
            }
            return resultat = (envoyer(port, message) ? Resultat.RELAYEE : Resultat.SANS_GARDE);
        } catch (Throwable t) {
            LOG.warn("Fond : garde d'instance unique indisponible ({}) — démarrage normal", t.toString());
            fermer();
            return resultat = Resultat.SANS_GARDE;
        }
    }

    private boolean verrouiller(Path lock) throws IOException {
        canal = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            verrou = canal.tryLock();
        } catch (OverlappingFileLockException deja) {
            verrou = null; // tenu par ce même processus (tests) : se comporter comme un second
        }
        if (verrou == null) fermerCanal();
        return verrou != null;
    }

    /** Une version plus ancienne tient la place : elle la cède, ou, si elle ne sait pas le faire, on ferme ses processus. */
    private boolean prendreLaPlace(Path lock, Path port, String message) throws IOException, InterruptedException {
        if (version.isBlank()) return false;
        String enPlace = versionEnPlace(port);
        if (enPlace != null && !Relais.plusRecente(version, enPlace)) return false;
        boolean partie = enPlace != null ? envoyer(port, CEDER + " " + message) : Relais.fermerAnciennes();
        LOG.info("Fond : la {} remplace la {} : {}", version, enPlace == null ? "version précédente" : enPlace, partie ? "accepté" : "pas maintenant");
        for (long fin = System.currentTimeMillis() + DELAI_RELAIS_MS; partie && System.currentTimeMillis() < fin; Thread.sleep(100))
            if (verrouiller(lock)) return true;
        return false;
    }

    /** La version du launcher en place, ou {@code null} s'il est trop ancien pour l'avoir écrite. */
    private String versionEnPlace(Path port) {
        try {
            String[] v = Files.readString(port.resolveSibling("instance.version"), StandardCharsets.UTF_8).trim().split(" ", 2);
            // le port change à chaque démarrage : un fichier laissé par un launcher précédent ne trompe pas
            return v[0].equals(Files.readString(port, StandardCharsets.UTF_8).trim().split(" ", 2)[0]) ? v[1] : null;
        } catch (IOException | RuntimeException absente) {
            return null;
        }
    }

    private void ecouter(Path port, Consumer<String> recepteur) throws IOException {
        serveur = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        String jeton = HexFormat.of().formatHex(b);
        ecrire(port.resolveSibling("instance.version"), serveur.getLocalPort() + " " + version);
        ecrire(port, serveur.getLocalPort() + " " + jeton);
        Thread t = new Thread(() -> boucle(jeton, recepteur), "nyle-instance-unique");
        t.setDaemon(true);
        t.start();
    }

    private static void ecrire(Path fichier, String texte) throws IOException {
        Path tmp = fichier.resolveSibling(fichier.getFileName() + ".tmp");
        Files.writeString(tmp, texte, StandardCharsets.UTF_8);
        Files.move(tmp, fichier, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private void boucle(String jeton, Consumer<String> recepteur) {
        while (serveur != null && !serveur.isClosed()) {
            try (Socket s = serveur.accept()) {
                s.setSoTimeout(DELAI_MS);
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                String ligne = in.readLine();
                if (ligne == null || !ligne.startsWith(jeton + " ")) continue;
                String msg = ligne.substring(jeton.length() + 1);
                boolean cession = msg.startsWith(CEDER + " ");
                boolean oui = !cession || accepteDeCeder.test(msg.substring(CEDER.length() + 1));
                OutputStream out = s.getOutputStream();
                out.write((oui ? "OK\n" : "NON\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                if (!oui) continue;
                try { recepteur.accept(msg); } catch (Throwable e) { LOG.warn("Fond : message « {} » : {}", msg, e.toString()); }
            } catch (IOException e) {
                if (serveur == null || serveur.isClosed()) return;
            }
        }
    }

    private static boolean envoyer(Path port, String message) {
        try {
            String[] p = Files.readString(port, StandardCharsets.UTF_8).trim().split(" ", 2);
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), Integer.parseInt(p[0])), DELAI_MS);
                s.setSoTimeout(DELAI_MS);
                s.getOutputStream().write((p[1] + " " + message + "\n").getBytes(StandardCharsets.UTF_8));
                s.getOutputStream().flush();
                String r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)).readLine();
                return "OK".equals(r);
            }
        } catch (Throwable t) {
            LOG.warn("Fond : le launcher déjà ouvert ne répond pas ({}) — démarrage sans garde", t.toString());
            return false;
        }
    }

    private void fermerCanal() {
        try { if (canal != null) canal.close(); } catch (IOException ignored) { }
        canal = null;
    }

    void fermer() {
        try { if (serveur != null) serveur.close(); } catch (IOException ignored) { }
        serveur = null;
        try { if (verrou != null) verrou.release(); } catch (IOException ignored) { }
        verrou = null;
        fermerCanal();
    }
}
