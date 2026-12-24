package fr.nylerp.launcher.update;

import com.google.gson.Gson;
import fr.nylerp.launcher.config.AppPaths;
import fr.nylerp.launcher.config.Constants;
import fr.nylerp.launcher.util.Downloader;
import fr.nylerp.launcher.util.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reconciles the local game directory with the remote manifest:
 *  1. Downloads the latest manifest.json
 *  2. Compares SHA-256 of each local file to the manifest entry
 *  3. Downloads missing/outdated files
 *  4. Deletes local files under /mods, /config, /resourcepacks that are no longer listed
 *     (so removing a mod on server side removes it client side at next launch)
 */
public final class ModpackUpdater {

    private static final Logger LOG = LoggerFactory.getLogger(ModpackUpdater.class);
    private static final Gson GSON = new Gson();

    public interface Listener {
        void onStatus(String line);
        void onProgress(int done, int total, long bytesDone, long bytesTotal);
    }

    private final Listener listener;

    public ModpackUpdater(Listener listener) {
        this.listener = listener;
    }

    /**
     * Checks whether the remote manifest's version differs from the cached one.
     * Returns true when an update is available (including the first-run case
     * where the local cache doesn't exist yet). Network failures are treated
     * as "no update" so the UI stays usable offline.
     */
    /**
     * Le contrôle de mise à jour a-t-il ÉCHOUÉ à joindre le serveur ? Lu par l'interface pour le
     * DIRE au joueur. Sans ce drapeau, un échec réseau est indiscernable d'un « tu es à jour » —
     * et c'est exactement le bug qui a laissé des clients six versions en retard sans un mot.
     */
    private static volatile boolean lastCheckFailed = false;

    public static boolean lastCheckFailed() { return lastCheckFailed; }

    /**
     * Le manifeste distant diffère-t-il du cache ?
     *
     * <h2>Le bug corrigé ici (2026-08-03)</h2>
     * Cette méthode récupérait le manifeste avec {@link Downloader#toStringQuick}, dont le délai
     * est de <b>12 secondes</b> — puis avalait toute exception en rendant {@code false}, c'est-à-dire
     * « tu es à jour ».
     *
     * <p>Le manifeste pèse aujourd'hui <b>310 Ko</b>, et le commentaire de {@link #sync} documente
     * des incidents de CDN GitHub à <b>~2,8 Ko/s</b> : à ce débit il faut <b>110 secondes</b>. Le
     * délai était donc franchi systématiquement. Résultat mesuré : le launcher est resté figé sur
     * {@code prod-session2-56103} pendant six versions de pack, lançant un client périmé
     * <b>sans jamais l'afficher</b>. Le joueur croyait son jeu à jour.
     *
     * <p>Deux corrections, et la seconde compte autant que la première :
     * <ol>
     *   <li>on récupère désormais avec un budget de <b>45 s par tentative, trois tentatives</b>, et
     *       en demandant la compression — un JSON de 310 Ko se comprime massivement ;</li>
     *   <li><b>un échec n'est plus silencieux</b> : {@link #lastCheckFailed()} le signale à
     *       l'interface. Un contrôle qui échoue et un contrôle qui réussit ne doivent JAMAIS
     *       produire le même résultat visible — c'est ce qui a rendu la panne invisible pendant
     *       des semaines.</li>
     * </ol>
     */
    public static boolean hasUpdate() {
        lastCheckFailed = false;
        try {
            Manifest remote = Manifest.lire(Downloader.toStringPatient(manifestUrl(), 45, 3));
            Manifest local = enPlace();
            String defaut = Manifest.defaut(remote, local);
            if (defaut != null) {
                LOG.warn("Manifeste publié refusé ({})", defaut);
                lastCheckFailed = true;
                return false;
            }
            if (remote.jeux != null) jeux = remote.jeux;
            return local == null || !remote.version.equals(local.version);
        } catch (Exception e) {
            LOG.warn("Modpack update check failed: {}", e.toString());
            lastCheckFailed = true;
            return false;
        }
    }

    /** La liste installée, celle qu'une publication ratée ne remplace pas ; {@code null} si aucune n'est utilisable. */
    private static Manifest enPlace() {
        try {
            Path cache = AppPaths.manifestCache();
            Manifest m = Files.exists(cache) ? Manifest.lire(fr.nylerp.launcher.util.LectureTexte.lire(cache)) : null;
            return Manifest.defaut(m, null) == null ? m : null;
        } catch (IOException e) {
            LOG.warn("Manifeste gardé illisible : {}", e.toString());
            return null;
        }
    }

    private static volatile Map<String, Manifest.Jeu> jeux;

    /**
     * Ce que le pack des mini-jeux dit de ce jeu : lu dans le dernier manifeste vu, sinon dans celui gardé à
     * l'installation. {@code null} si on n'en sait rien — l'écran n'affiche alors aucun chiffre.
     */
    public static Manifest.Jeu jeu(String id) {
        if (jeux == null) {
            try {
                Path cache = AppPaths.manifestCache(fr.nylerp.launcher.config.ModeDeJeu.MINIJEUX);
                Manifest m = Files.exists(cache) ? GSON.fromJson(fr.nylerp.launcher.util.LectureTexte.lire(cache), Manifest.class) : null;
                if (m != null && m.jeux != null) jeux = m.jeux;
            } catch (Exception e) {
                LOG.warn("Jeux du pack illisibles : {}", e.toString());
            }
        }
        return jeux == null ? null : jeux.get(id);
    }

    /**
     * Manifest URL with a cache-busting query string. GitHub Releases' CDN
     * sometimes serves stale manifests for several minutes after re-upload,
     * leaving the launcher convinced there's "nothing to download". Appending
     * a unique ?t= param forces a fresh fetch each call.
     */
    /** URL de base du manifest — package-private et non-finale UNIQUEMENT pour que les tests
     *  puissent la pointer sur un serveur HTTP local (sain/lent/mort). {@code null} en
     *  production : l'URL est alors DEMANDÉE À CHAQUE APPEL, parce qu'elle dépend du mode de
     *  jeu et que celui-ci change en cours d'exécution. Figée dans un champ statique, elle
     *  aurait gardé le mode du démarrage et fait télécharger le mauvais pack après une
     *  bascule — en silence, le manifeste répondant parfaitement. */
    static String manifestBaseUrl = null;

    private static String manifestUrl() {
        String base = manifestBaseUrl != null ? manifestBaseUrl : Constants.manifestUrl();
        return base + "?t=" + System.currentTimeMillis();
    }

    /** Prevents concurrent sync() calls — double-clicking "Mettre à jour" or clicking
     *  "Mettre à jour" while a Play-triggered sync is already running used to spawn two
     *  threads racing on the same files, which manifested as the download stalling halfway
     *  through then re-fetching the manifest mid-way (per user log:
     *  "↓ config/ferritecore.mixin.properties [...] Téléchargement du manifest… [...]
     *  ↓ config/ferritecore.mixin.properties"). */
    private static final java.util.concurrent.atomic.AtomicBoolean SYNCING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** Une synchronisation tourne-t-elle ? Lu par le pré-téléchargement de fond pour lui céder la place. */
    public static boolean syncEnCours() { return SYNCING.get(); }

    public void sync() throws IOException {
        if (!SYNCING.compareAndSet(false, true)) {
            LOG.info("sync() ignored — another modpack sync is already running");
            status("Synchronisation déjà en cours…");
            return;
        }
        try {
            doSync();
        } finally {
            SYNCING.set(false);
        }
    }

    private void doSync() throws IOException {
        status("Téléchargement du manifest…");
        String json;
        boolean fromCache = false;
        try {
            json = Downloader.toStringPatient(manifestUrl(), 45, 3);
        } catch (IOException fetchErr) {
            // Le CDN GitHub Releases est régulièrement effondré/injoignable (incidents
            // 2026-07-09 et 2026-07-10, débit ~2,8 Ko/s). Un joueur qui a DÉJÀ tous les fichiers
            // ne doit pas être bloqué en boucle sur « Téléchargement du manifest… » pour ça :
            // on retombe sur le dernier manifest validé en cache. Les SHA locaux sont ensuite
            // vérifiés contre lui — s'ils correspondent tous (joueur à jour), le lancement se
            // poursuit sans jamais retoucher GitHub. Pas de cache (toute 1re install) → on laisse
            // remonter l'erreur : impossible de savoir quoi installer sans le manifest.
            Path cache = AppPaths.manifestCache();
            if (!Files.exists(cache)) throw fetchErr;
            LOG.warn("Manifest fetch failed ({}), falling back to cached manifest (offline-resilient launch)",
                    fetchErr.toString());
            status("Serveur de mise à jour injoignable — vérification locale…");
            json = fr.nylerp.launcher.util.LectureTexte.lire(cache);
            fromCache = true;
        }
        Manifest enPlace = enPlace();
        Manifest remote = Manifest.lire(json);
        String defaut = Manifest.defaut(remote, enPlace);
        if (defaut != null) {
            LOG.warn("Manifeste refusé ({}), installation gardée : {}", defaut, enPlace != null);
            if (enPlace == null) throw new IOException("Mise à jour incomplète côté serveur (" + defaut + "). Réessaie dans quelques minutes.");
            status("Mise à jour incomplète côté serveur : ton installation est gardée…");
            remote = enPlace;
            fromCache = true;
        }

        // Cache it locally so we know what was installed (skip si on VIENT de le lire du cache).
        if (!fromCache) Files.writeString(AppPaths.manifestCache(), json);

        Path gameDir = AppPaths.gameDir();
        Path modsDir = gameDir.resolve("mods");

        // Fichiers du pack que le joueur a coupés dans les réglages (Nvidium, 12/12/2026) : le cache
        // garde le manifeste entier, mais la suite (téléchargement, contrôle d'empreinte, nettoyage)
        // ne les voit plus, et le jar déjà en place est retiré.
        fr.nylerp.launcher.config.ModeDeJeu mode = fr.nylerp.launcher.config.ModeDeJeu.courant();
        remote.files = OptionalMods.retenus(remote.files, mode);
        OptionalMods.retirerRefuses(modsDir, mode);

        // Filenames of mods/ entries in the current manifest (the canonical
        // versions we must end up with exactly once each).
        Set<String> modsManifestNames = new HashSet<>();
        for (ManifestEntry e : remote.files) {
            String pth = e.path.replace('\\', '/');
            if (pth.startsWith("mods/")) modsManifestNames.add(pth.substring(pth.lastIndexOf('/') + 1));
        }

        // One-time startup dedup: if a previous (record-gated) cleanup left an
        // OLD version of a managed mod next to the new one, purge the stale
        // duplicate now, keeping the manifest-listed version. Robust against a
        // stale/empty .nyle_managed_mods record and asset-name sanitization.
        dedupExistingMods(modsDir, modsManifestNames);

        // Un jar tronqué (téléchargement coupé) empêche Fabric de démarrer : on le retire ici, la passe 1 le retélécharge.
        JarsAbimes.purger(modsDir, AppPaths.launcherState().resolve("jars-sains.json"));

        int total = remote.files.size();
        int done = 0;
        long bytesTotal = remote.files.stream().mapToLong(f -> Math.max(0, f.size)).sum();
        long bytesDone = 0;

        // Cache de SHA par (taille, mtime) : la passe d'intégrité des 1171 fichiers passe de ~30 s
        // (re-hachage de ~1,2 Go à CHAQUE « Jouer ») à ~1 s quand rien n'a changé. Voir HashCache.
        Path hashCacheFile = AppPaths.launcherState().resolve("hashcache.json");
        HashCache hashes = HashCache.load(hashCacheFile);
        try {
        // PASSE 1 (rapide, séquentielle) : ce qui est déjà bon est compté, le reste est mis en file.
        List<ManifestEntry> aTelecharger = new ArrayList<>();
        for (ManifestEntry e : remote.files) {
            Path local = gameDir.resolve(e.path);
            // First-install-only entries (options.txt, certain configs) are
            // pulled exactly once. After that, the user's customisations win
            // — even if the publisher pushes a new manifest with a different
            // SHA, we leave the local file untouched so settings like
            // renderDistance, guiScale, keybinds aren't reset on every
            // modpack update.
            // Abîmé (octets nuls laissés par un arrêt brutal de l'ordinateur) = absent : remis d'après le pack (12/12/2026).
            boolean abime = e.firstInstallOnly && Files.exists(local) && ReglagesAbimes.abime(local);
            if (abime) LOG.warn("Réglages abîmés (octets nuls), remis d'après le pack : {}", e.path);
            if (e.firstInstallOnly && Files.exists(local) && !abime) {
                done++;
                bytesDone += Math.max(0, e.size);
                listener.onProgress(done, total, bytesDone, bytesTotal);
                continue;
            }
            String localHash = hashes.sha(local);
            if (e.sha256 != null && e.sha256.equalsIgnoreCase(localHash)) {
                done++;
                bytesDone += Math.max(0, e.size);
                listener.onProgress(done, total, bytesDone, bytesTotal);
                continue;
            }
            aTelecharger.add(e);
        }
        // PASSE 2 : les téléchargements, EN PARALLÈLE. Un par un, une mise à jour complète du pack
        // (≈ 1 Go, ~300 fichiers) attendait la fin de chaque fichier avant d'ouvrir le suivant — et le
        // débit d'UNE connexion au CDN est souvent bridé. À plusieurs, le même total arrive bien plus
        // vite. Chaque fichier garde exactement le traitement d'avant : ancienne version du mod
        // retirée, téléchargement, empreinte vérifiée ; la première erreur arrête tout.
        if (!aTelecharger.isEmpty()) {
            telechargerEnParallele(aTelecharger, gameDir, modsDir, modsManifestNames, hashes, done, total, bytesDone, bytesTotal);
        }
        } finally {
            hashes.save(hashCacheFile);
        }

        // Cleanup — remove managed files that disappeared from manifest.
        // Three exclusion lists protect files we must keep:
        //   1. Optional-mod jar filenames toggled by the user via Settings
        //      (Bobby, Litematica, …). They live in mods/ but are NOT in the
        //      manifest, so the naive "delete everything not in manifest"
        //      sweep would wipe them on every sync.
        //   2. config/ subtrees that hold user-tweaked per-mod settings.
        //      We deliberately don't sync user-touchable mod configs through
        //      the manifest (handled by firstInstallOnly above), so cleanup
        //      doesn't even walk config/.
        //   3. shaderpacks/ — REMOVED from the cleanup loop on 2026-05-17
        //      because the modpack never ships shader packs ourselves: every
        //      .zip in there is user-installed. The previous behaviour wiped
        //      them on every sync; user reported losing both the pack and
        //      effectively their settings (which still lived in config/iris/
        //      but were useless without the pack file). Shaderpacks now live
        //      under the user's exclusive control.
        //   4. resourcepacks/ — REMOVED from the cleanup loop on 2026-06-21.
        //      The modpack's own NYLERP-PACK.zip is still synced via the
        //      manifest (so it's installed/updated), but any OTHER .zip in
        //      resourcepacks/ is user-installed; the previous sweep wiped
        //      user-added texture packs on every sync. Resource packs now
        //      live under the user's exclusive control, like shaderpacks.
        Set<Path> expected = new HashSet<>();
        for (ManifestEntry e : remote.files) expected.add(gameDir.resolve(e.path).normalize());
        Set<String> optionalModNames = new HashSet<>(OptionalMods.filenames(fr.nylerp.launcher.config.ModeDeJeu.courant()));

        // ── Les mods AJOUTÉS PAR LE JOUEUR sont SACRÉS (jamais supprimés) ───
        //   5. mods/ — on ne supprime QUE les mods que CE LAUNCHER a installés :
        //      un jar présent dans un manifeste PRÉCÉDENT (enregistré dans
        //      .nyle_managed_mods). Un jar que le joueur a déposé lui-même dans
        //      mods/ n'est jamais dans ce record → il survit à chaque sync. Un
        //      mod managé n'est supprimé que quand il quitte le manifeste
        //      (ex. un bump de pack qui retire l'ancien fichier).
        Path managedRecord = gameDir.resolve(".nyle_managed_mods");
        Set<String> newManaged = new HashSet<>();
        for (ManifestEntry e : remote.files) {
            String pth = e.path.replace('\\', '/');
            if (pth.startsWith("mods/")) newManaged.add(pth.substring(pth.lastIndexOf('/') + 1));
        }
        Set<String> prevTmp = readManaged(managedRecord);
        // Premier lancement sur ce build (pas de record) : on adopte le manifeste
        // courant comme set managé, pour ne JAMAIS effacer un jar perso préexistant
        // lors de la mise à jour vers cette version du launcher.
        final Set<String> prevManaged = prevTmp.isEmpty() ? new HashSet<>(newManaged) : prevTmp;

        for (String sub : new String[]{"mods"}) {
            Path dir = gameDir.resolve(sub);
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(Files::isRegularFile)
                    .filter(p -> prevManaged.contains(p.getFileName().toString())) // launcher-managé uniquement — jars perso intouchés
                    .filter(p -> !expected.contains(p.normalize()))
                    .filter(p -> !optionalModNames.contains(p.getFileName().toString()))
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                            LOG.info("Removed stale managed mod: {}", gameDir.relativize(p));
                        } catch (Exception ex) {
                            LOG.warn("Could not delete {}: {}", p, ex.toString());
                        }
                    });
            }
        }
        writeManaged(managedRecord, newManaged);

        status("Modpack à jour (" + total + " fichiers)");
    }

    /** Téléchargements simultanés : assez pour remplir la ligne, assez peu pour ménager les CDN. */
    static final int TELECHARGEMENTS_SIMULTANES = 4;

    private void telechargerEnParallele(List<ManifestEntry> fichiers, Path gameDir, Path modsDir, Set<String> modsManifestNames, HashCache hashes,
                                        int dejaFaits, int total, long octetsDeja, long octetsTotal) throws IOException {
        // Les anciennes versions des mods sont retirées AVANT, une fois, sur ce fil : deux tâches ne
        // nettoient jamais le même préfixe de mod en même temps.
        for (ManifestEntry e : fichiers) {
            String pth = e.path.replace('\\', '/');
            if (pth.startsWith("mods/")) removeOtherVersions(modsDir, gameDir.resolve(e.path).getFileName().toString(), modsManifestNames);
        }
        java.util.concurrent.atomic.AtomicInteger faits = new java.util.concurrent.atomic.AtomicInteger(dejaFaits);
        java.util.concurrent.atomic.AtomicLong octets = new java.util.concurrent.atomic.AtomicLong(octetsDeja);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(TELECHARGEMENTS_SIMULTANES, r -> {
            Thread t = new Thread(r, "nyle-telechargement");
            t.setDaemon(true);
            return t;
        });
        java.util.concurrent.ExecutorCompletionService<Void> fin = new java.util.concurrent.ExecutorCompletionService<>(pool);
        try {
            for (ManifestEntry e : fichiers) {
                fin.submit(() -> {
                    Path local = gameDir.resolve(e.path);
                    status("↓ " + e.path);
                    // Pré-téléchargé en fond ? Le fichier est pris dans la réserve au lieu d'être
                    // retéléchargé ; l'empreinte est revérifiée juste en dessous comme pour un
                    // téléchargement.
                    if (!fr.nylerp.launcher.update.pretelechargement.Reserve.adopter(e.sha256, local)) {
                        Downloader.toFile(e.url, local, null);
                    }
                    String apres = Hashing.sha256(local);
                    if (e.sha256 != null && !e.sha256.equalsIgnoreCase(apres)) {
                        // Empreinte fausse : on ne laisse JAMAIS le fichier abîmé en place ; une seule nouvelle tentative.
                        Files.deleteIfExists(local);
                        Downloader.toFile(e.url, local, null);
                        apres = Hashing.sha256(local);
                        if (!e.sha256.equalsIgnoreCase(apres)) {
                            Files.deleteIfExists(local);
                            throw new IOException("Checksum KO pour " + e.path);
                        }
                    }
                    hashes.put(local, apres);
                    int d = faits.incrementAndGet();
                    long b = octets.addAndGet(Math.max(0, e.size));
                    synchronized (this) { listener.onProgress(d, total, b, octetsTotal); }
                    return null;
                });
            }
            for (int i = 0; i < fichiers.size(); i++) {
                try {
                    fin.take().get();
                } catch (java.util.concurrent.ExecutionException ex) {
                    Throwable c = ex.getCause();
                    throw c instanceof IOException io ? io : new IOException(c);
                }
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IOException("Téléchargement interrompu", ie);
        } finally {
            pool.shutdownNow();   // première erreur : on n'attend pas les autres
        }
    }

    private synchronized void status(String line) {
        LOG.info(line);
        if (listener != null) listener.onStatus(line);
    }

    /**
     * Matches a versioned jar name: {@code <name>-<version>.jar} where the version
     * starts with a digit. Group 1 captures the stable mod prefix INCLUDING the
     * trailing dash (e.g. {@code nylecontent-} from {@code nylecontent-1.5.91.jar},
     * {@code fabric-api-} from {@code fabric-api-0.116.12+1.21.1.jar}). The version
     * token may contain digits, dots, {@code +}, {@code _} and further dashes
     * (so multi-segment loader versions like {@code 1.21.1-1.3.3} stay in the
     * version part, not the prefix).
     */
    private static final Pattern VERSIONED_JAR =
            Pattern.compile("^(.*?-)\\d[0-9A-Za-z.+_-]*\\.jar$", Pattern.CASE_INSENSITIVE);

    /**
     * Derives the stable mod prefix from a jar filename by stripping the trailing
     * {@code -<version>.jar}. Returns {@code null} when the name has no recognisable
     * version segment (so non-versioned jars are never grouped/deleted by prefix).
     *
     * <p>Examples:
     * <ul>
     *   <li>{@code nylecontent-1.5.91.jar} → {@code nylecontent-}</li>
     *   <li>{@code nyleessentials-2.16.84.jar} → {@code nyleessentials-}</li>
     *   <li>{@code fabric-api-0.116.12+1.21.1.jar} → {@code fabric-api-}</li>
     *   <li>{@code spark.jar} → {@code null}</li>
     * </ul>
     */
    static String modPrefix(String jarName) {
        if (jarName == null) return null;
        Matcher m = VERSIONED_JAR.matcher(jarName);
        return m.matches() ? m.group(1) : null;
    }

    /**
     * Before copying a freshly-downloaded manifest jar into {@code mods/}, remove
     * every OTHER local jar that is the SAME mod under a different filename
     * (i.e. shares the same {@link #modPrefix} but has a different version). This
     * guarantees exactly ONE version of each managed mod regardless of the state
     * of the {@code .nyle_managed_mods} record or any GitHub asset-name
     * sanitization that could have desynced it. A jar the manifest lists is never
     * deleted, the target included: two jars of one pack may differ by a number
     * only ({@code vues-1.jar}, {@code vues-2.jar}). Non-versioned jars (no prefix)
     * are left untouched.
     */
    private static void removeOtherVersions(Path modsDir, String keepFileName, Set<String> modsManifestNames) {
        String prefix = modPrefix(keepFileName);
        if (prefix == null || !Files.isDirectory(modsDir)) return;
        try (Stream<Path> list = Files.list(modsDir)) {
            list.filter(Files::isRegularFile)
                .filter(p -> {
                    String n = p.getFileName().toString();
                    return n.endsWith(".jar")
                            && !modsManifestNames.contains(n)
                            && prefix.equals(modPrefix(n));
                })
                .forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                        LOG.info("Removed duplicate version of {}: {}", prefix, p.getFileName());
                    } catch (Exception ex) {
                        LOG.warn("Could not delete duplicate {}: {}", p, ex.toString());
                    }
                });
        } catch (Exception ex) {
            LOG.warn("removeOtherVersions failed for {}: {}", keepFileName, ex.toString());
        }
    }

    /**
     * One-time dedup pass run at the START of every sync: for any mod that has
     * MULTIPLE versioned jars in {@code mods/}, keep every one the current
     * manifest lists and delete the rest. If the manifest lists none of
     * them (e.g. a mod dropped from the pack — handled by the normal cleanup
     * below), this pass leaves them alone. Only acts on prefixes that actually
     * have a duplicate, so single-version mods and user-added jars are untouched.
     *
     * @param modsManifestNames filenames of {@code mods/} entries in the current manifest
     */
    private void dedupExistingMods(Path modsDir, Set<String> modsManifestNames) {
        if (!Files.isDirectory(modsDir)) return;
        // Group local versioned jars by stable prefix.
        Map<String, List<Path>> byPrefix = new HashMap<>();
        try (Stream<Path> list = Files.list(modsDir)) {
            list.filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().endsWith(".jar"))
                .forEach(p -> {
                    String pre = modPrefix(p.getFileName().toString());
                    if (pre != null) byPrefix.computeIfAbsent(pre, k -> new ArrayList<>()).add(p);
                });
        } catch (Exception ex) {
            LOG.warn("dedupExistingMods scan failed: {}", ex.toString());
            return;
        }
        for (Map.Entry<String, List<Path>> en : byPrefix.entrySet()) {
            List<Path> jars = en.getValue();
            if (jars.size() < 2) continue; // no duplicate for this mod
            List<Path> stale = jars.stream()
                    .filter(p -> !modsManifestNames.contains(p.getFileName().toString()))
                    .toList();
            if (stale.size() == jars.size()) continue; // none manifest-listed → leave to normal cleanup/user control
            for (Path p : stale) {
                try {
                    Files.deleteIfExists(p);
                    LOG.info("Dedup: removed stale duplicate {}", p.getFileName());
                } catch (Exception ex) {
                    LOG.warn("Dedup could not delete {}: {}", p, ex.toString());
                }
            }
        }
    }

    /** Lit le set des mods managés par le launcher ({@code .nyle_managed_mods}). Vide si absent. */
    private static Set<String> readManaged(Path record) {
        Set<String> s = new HashSet<>();
        try {
            if (Files.exists(record)) {
                for (String line : fr.nylerp.launcher.util.LectureTexte.lignes(record)) {
                    String t = line.trim();
                    if (!t.isEmpty()) s.add(t);
                }
            }
        } catch (Exception ignored) {}
        return s;
    }

    /** Persiste le set des mods managés (filenames de {@code mods/} du manifeste courant). */
    private static void writeManaged(Path record, Set<String> names) {
        try {
            Files.write(record, new java.util.ArrayList<>(names));
        } catch (Exception e) {
            LOG.warn("Could not write managed-mods record {}: {}", record, e.toString());
        }
    }
}
