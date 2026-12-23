package fr.nylerp.launcher.update;

import fr.nylerp.launcher.config.AppPaths;
import fr.nylerp.launcher.config.ModeDeJeu;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One-shot self-heal for stale {@code servers.dat} entries.
 *
 * <p>Background: {@code servers.dat} is shipped {@code firstInstallOnly} in the
 * manifest — pulled exactly once on first install and never re-pulled after
 * that (see {@link ModpackUpdater}'s firstInstallOnly guard, which preserves
 * the user's last-played / favourites). Older installs therefore keep server
 * entries that point DIRECTLY at a backend
 * ({@code game45-fr.hosterfy.com:20652}, {@code 83.143.117.51:20652},
 * {@code play.nylerp.fr:25565}). Those backends are now proxy-only and REJECT
 * direct connections, so the player gets intermittent
 * "connecte-toi via play.nylerp.fr" failures. The clean pack ships a single
 * correct entry ({@code NYLE RP → play.nylerp.fr}).
 *
 * <p>{@link #sweep()} detects any deprecated host:port substring in the raw
 * bytes of {@code servers.dat} and, if found, deletes the file. Deleting it
 * makes it ABSENT, so the firstInstallOnly guard no longer short-circuits and
 * {@link ModpackUpdater} re-pulls the clean copy from the manifest on the very
 * next sync. This MUST therefore run BEFORE the modpack sync.
 *
 * <p>We deliberately do NOT parse the NBT. {@code servers.dat} is a tiny
 * uncompressed NBT blob where host strings are stored verbatim as UTF-8; a raw
 * byte-substring check is reliable and carries zero risk of corrupting the file
 * through a partial/buggy re-encode. The decision is binary: clean, or delete
 * and let the manifest re-pull.
 */
public final class ServerListSanitizer {

    private static final Logger LOG = LoggerFactory.getLogger(ServerListSanitizer.class);

    /** Deprecated direct-backend markers. Presence of ANY of these in
     *  servers.dat means the file predates the proxy migration and must be
     *  re-pulled clean. Stored as ASCII byte patterns (host strings are plain
     *  UTF-8/ASCII inside the NBT). */
    private static final String[] DEPRECATED_MARKERS = {
            "game45-fr.hosterfy.com",
            "83.143.117.51:20652",
            "play.nylerp.fr:25565",
    };

    /**
     * L'adresse des mini-jeux jusqu'à la 1.1.16. Elle mène toujours au serveur, mais le jeu range l'accord donné au pack de
     * ressources avec l'adresse exacte : sans ce remplacement, il reposerait la question à chaque joueur déjà installé.
     */
    private static final String ANCIENNE_ADRESSE_MINIJEUX = "bw.nylerp.fr:20161";

    /**
     * Inspects {@code <gameDir>/servers.dat} and deletes it if it still carries
     * any deprecated direct-backend entry, so the firstInstallOnly manifest
     * pull restores the clean proxy-only list. Never throws — a self-heal
     * failure must not block launch.
     */
    public static void sweep() {
        Path serversDat = AppPaths.gameDir().resolve("servers.dat");

        // ── LES INSTANCES QUI VISENT UN SERVEUR EN DIRECT ───────────────────────────────────
        //    Deux cas, une seule règle : quand on ne passe pas par le proxy, on écrit une liste
        //    à entrée UNIQUE pointant sur le bon serveur, et on court-circuite le nettoyage de
        //    production (qui, lui, force play.nylerp.fr et supprimerait justement cette entrée).
        //
        //    · le canal DEV (owner 2026-07-21) vise le serveur de dev ;
        //    · le mode POKÉNYLE vise le serveur Cobblemon, que le proxy ne route pas encore.
        //
        //    Pourquoi l'ÉCRIRE plutôt que compter sur la connexion automatique au lancement :
        //    si celle-ci échoue — serveur en train de redémarrer, coupure réseau — le joueur
        //    retombe sur un menu multijoueur VIDE et n'a aucun moyen de réessayer sans taper
        //    une adresse IP à la main. L'entrée dans la liste est le filet de sécurité.
        ModeDeJeu mode = ModeDeJeu.courant();
        // Les mini-jeux ont leur propre dossier : leur adresse est posée une fois, puis la liste appartient au joueur.
        // Le reste (anciennes adresses, marqueur de remise à zéro, commun à tous les univers) ne regarde que NyleRP.
        if (mode == ModeDeJeu.MINIJEUX) {
            if (!Files.exists(serversDat)) ecrireServeurUnique(serversDat, mode.titre, true);
            else changerAdresse(serversDat, ANCIENNE_ADRESSE_MINIJEUX,
                    fr.nylerp.launcher.config.Constants.serverHost() + ":" + fr.nylerp.launcher.config.Constants.serverPort());
            return;
        }
        boolean enDirect = fr.nylerp.launcher.config.Channel.isDev() || mode == ModeDeJeu.POKENYLE;
        if (enDirect) {
            ecrireServeurUnique(serversDat, fr.nylerp.launcher.config.Channel.isDev() ? "NYLE RP DEV" : mode.titre, false);
            return;
        }

        // RESET UNIQUE (v2) — purge l'ancienne liste multi-serveurs et ne garde QUE play.nylerp.fr.
        // On supprime servers.dat une seule fois (gardé par un marqueur d'état) : la liste propre à
        // entrée unique est alors re-pull via l'entrée firstInstallOnly du manifest. Le marqueur
        // évite de réinitialiser à chaque lancement → on ne combat pas les serveurs que le joueur
        // ajouterait ensuite. Sur une install neuve servers.dat est absent : deleteIfExists est un
        // no-op sûr et le marqueur est quand même posé (pas de reset répété).
        try {
            Path marker = AppPaths.launcherState().resolve("serverlist_reset_v2");
            if (!Files.exists(marker)) {
                Files.deleteIfExists(serversDat);
                Files.writeString(marker, "done");
                LOG.info("Reset unique de la liste serveurs : servers.dat purgé → re-pull "
                        + "de la liste propre (play.nylerp.fr uniquement)");
                return;
            }
        } catch (Exception ex) {
            LOG.warn("server list one-time reset failed (left untouched): {}", ex.toString());
        }

        if (!Files.exists(serversDat)) {
            return; // nothing to heal — ModpackUpdater will pull a fresh copy
        }
        try {
            byte[] bytes = Files.readAllBytes(serversDat);
            String marker = findDeprecatedMarker(bytes);
            if (marker == null) {
                return; // already clean
            }
            Files.deleteIfExists(serversDat);
            LOG.info("Self-heal: deleted stale servers.dat (found deprecated entry '{}') — "
                    + "modpack sync will re-pull the clean proxy-only server list", marker);
        } catch (Exception ex) {
            LOG.warn("servers.dat self-heal failed (left untouched): {}", ex.toString());
        }
    }

    /**
     * Met la nouvelle adresse à la place de l'ancienne dans la liste du joueur : son nom, l'accord donné au pack de ressources,
     * l'ordre et les autres serveurs restent. Rien à faire s'il a retiré notre serveur, ou s'il a déjà la nouvelle adresse.
     * Dans ce format, un texte n'est précédé que de sa propre longueur : le remplacer ne dérange rien d'autre.
     */
    private static void changerAdresse(Path serversDat, String ancienne, String nouvelle) {
        try {
            byte[] liste = Files.readAllBytes(serversDat), avant = texte(ancienne), apres = texte(nouvelle);
            int ou = indexOf(liste, avant);
            if (ou < 0 || indexOf(liste, apres) >= 0) return;
            java.io.ByteArrayOutputStream neuve = new java.io.ByteArrayOutputStream(liste.length + apres.length);
            neuve.write(liste, 0, ou);
            neuve.write(apres);
            neuve.write(liste, ou + avant.length, liste.length - ou - avant.length);
            Path tmp = serversDat.resolveSibling("servers.dat.nouveau");
            Files.write(tmp, neuve.toByteArray());
            Files.move(tmp, serversDat, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            LOG.info("servers.dat : {} devient {}", ancienne, nouvelle);
        } catch (Exception ex) {
            LOG.warn("changement d'adresse dans servers.dat échoué (liste laissée telle quelle) : {}", ex.toString());
        }
    }

    /** Un texte tel que {@code servers.dat} le range : sa longueur, puis ses octets. */
    private static byte[] texte(String s) throws java.io.IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        new java.io.DataOutputStream(bos).writeUTF(s);
        return bos.toByteArray();
    }

    /** @param accepterTextures le pack de ressources du serveur se charge sans question (le serveur l'exige de toute façon) */
    private static void ecrireServeurUnique(Path serversDat, String nom, boolean accepterTextures) {
        try {
            Files.createDirectories(serversDat.getParent());
            Files.write(serversDat, serveurUnique(nom, accepterTextures));
            LOG.info("servers.dat écrit → « {} » ({}:{})", nom,
                    fr.nylerp.launcher.config.Constants.serverHost(),
                    fr.nylerp.launcher.config.Constants.serverPort());
        } catch (Exception ex) {
            LOG.warn("écriture de servers.dat échouée : {}", ex.toString());
        }
    }

    /** Returns the first deprecated marker found in the raw bytes, or null if
     *  the file is clean. Uses an ASCII byte-substring scan — no NBT parsing. */
    private static String findDeprecatedMarker(byte[] haystack) {
        for (String marker : DEPRECATED_MARKERS) {
            if (indexOf(haystack, marker.getBytes(StandardCharsets.US_ASCII)) >= 0) {
                return marker;
            }
        }
        return null;
    }

    /** Naive byte-substring search. servers.dat is a few hundred bytes, so the
     *  O(n*m) scan is negligible and avoids any charset/decoding ambiguity. */
    private static int indexOf(byte[] haystack, byte[] needle) {
        if (needle.length == 0 || haystack.length < needle.length) return -1;
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /**
     * Construit le contenu binaire d'un {@code servers.dat} vanilla (NBT NON compressé) contenant
     * UNE seule entrée, pointant sur le serveur du mode courant. Les chaînes NBT
     * ({@code short len + UTF-8}) sont exactement le format de
     * {@link java.io.DataOutputStream#writeUTF} → on s'en sert directement.
     *
     * @param nom le libellé affiché dans le menu multijoueur
     */
    private static byte[] serveurUnique(String nom, boolean accepterTextures) throws java.io.IOException {
        String ip = fr.nylerp.launcher.config.Constants.serverHost() + ":"
                + fr.nylerp.launcher.config.Constants.serverPort();
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream o = new java.io.DataOutputStream(bos)) {
            o.writeByte(10); o.writeUTF("");            // TAG_Compound racine (nom vide)
            o.writeByte(9);  o.writeUTF("servers");     // TAG_List "servers"
            o.writeByte(10);                            // type des éléments = TAG_Compound
            o.writeInt(1);                              // 1 serveur
            o.writeByte(8); o.writeUTF("name"); o.writeUTF(nom);
            o.writeByte(8); o.writeUTF("ip");   o.writeUTF(ip);
            if (accepterTextures) { o.writeByte(1); o.writeUTF("acceptTextures"); o.writeByte(1); }
            o.writeByte(0);                             // TAG_End de l'élément
            o.writeByte(0);                             // TAG_End de la racine
        }
        return bos.toByteArray();
    }

    private ServerListSanitizer() {}
}
