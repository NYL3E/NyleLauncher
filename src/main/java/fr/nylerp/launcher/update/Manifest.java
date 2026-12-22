package fr.nylerp.launcher.update;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.util.List;

/**
 * Remote manifest describing the current state of the modpack on disk
 * that the launcher should reproduce.
 *
 * Minimum shape:
 * <pre>
 * {
 *   "version":     "2026.04.23-1",
 *   "mcVersion":   "1.21.1",
 *   "loader":      { "type": "fabric", "version": "0.16.5" },
 *   "files": [
 *     {
 *       "path":   "mods/nylecontent-1.3.3.jar",
 *       "sha256": "abcd...",
 *       "size":   4006739,
 *       "url":    "https://github.com/.../nylecontent-1.3.3.jar"
 *     },
 *     ...
 *   ]
 * }
 * </pre>
 */
public final class Manifest {
    public String version;
    public String mcVersion;
    public Loader loader;
    public List<ManifestEntry> files;
    /**
     * À écrire par le publieur quand il retire exprès plus de la moitié du pack : sans ce mot, {@link #defaut} y voit une
     * erreur. À garder ensuite dans chaque manifeste : un joueur absent depuis longtemps compare à SA liste, pas à la dernière.
     */
    public boolean reductionVoulue;
    /** Les jeux du pack des mini-jeux (« bedwars »), pour l'écran du launcher ; absent des autres packs. */
    public java.util.Map<String, Jeu> jeux;

    public static final class Loader {
        public String type;     // "fabric", "forge", "neoforge"
        public String version;
    }

    /** Un jeu annoncé par le pack : ses modes ouverts et son nombre de cartes. */
    public static final class Jeu {
        public List<String> modes;
        public int cartes;
    }

    /** {@code null} si le texte est vide ou coupé en route. */
    public static Manifest lire(String json) {
        try {
            return new Gson().fromJson(json, Manifest.class);
        } catch (JsonParseException e) {
            return null;
        }
    }

    /**
     * Ce qui empêche d'appliquer {@code nouveau} à l'installation, ou {@code null} s'il est sain.
     *
     * <p>Le launcher retire les mods qui quittent la liste : une liste vide les retirait donc tous. C'est arrivé le
     * 22/12/2026, un manifeste sans fichier resté 45 secondes en ligne. Une telle publication est une erreur : on garde
     * le pack en place, la bonne liste suivra.
     *
     * @param enPlace la dernière liste acceptée ; {@code null} à la première installation
     */
    public static String defaut(Manifest nouveau, Manifest enPlace) {
        if (nouveau == null) return "fichier vide ou coupé";
        if (nouveau.version == null || nouveau.version.isBlank()) return "sans version";
        if (nouveau.files == null || nouveau.files.isEmpty()) return "sans aucun fichier";
        for (ManifestEntry e : nouveau.files) {
            if (e == null || vide(e.path) || vide(e.url)) return "un fichier sans chemin ou sans adresse";
        }
        int avant = enPlace == null || enPlace.files == null ? 0 : enPlace.files.size();
        int apres = nouveau.files.size();
        return !nouveau.reductionVoulue && apres * 2 < avant ? apres + " fichiers au lieu de " + avant : null;
    }

    private static boolean vide(String s) { return s == null || s.isBlank(); }
}
