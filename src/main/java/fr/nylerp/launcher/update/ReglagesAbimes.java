package fr.nylerp.launcher.update;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/**
 * Un fichier de réglages abîmé (12/12/2026) : un écran bleu de Windows pendant que le jeu enregistrait ses réglages
 * a laissé chez un joueur des fichiers de {@code config/} remplis d'octets nuls, et un mod plantait le jeu en les
 * lisant. Les fichiers du pack livrés « à la première installation seulement » ({@code firstInstallOnly}) ne sont
 * jamais réécrits quand ils existent : abîmés, ils sont désormais traités comme absents, donc remis d'après le pack.
 *
 * <p>Abîmé = non vide et entièrement fait d'octets nuls (toute extension), ou fichier texte de réglages contenant un
 * octet nul sans marque UTF-16 / UTF-32 en tête. Rien d'autre : ni validation de syntaxe, ni fichier vide.
 */
public final class ReglagesAbimes {

    private ReglagesAbimes() {}

    static final Set<String> TEXTE = Set.of("json", "json5", "toml", "properties", "cfg", "txt", "yml", "yaml",
            "ini", "conf", "snbt");
    /** Au-delà, on ne lit pas (aucun fichier de réglages n'est si gros) : jugé sain. */
    static final long TAILLE_MAX = 8L * 1024 * 1024;

    public static boolean abime(Path f) {
        try {
            if (!Files.isRegularFile(f)) return false;
            long taille = Files.size(f);
            if (taille == 0 || taille > TAILLE_MAX) return false;
            byte[] b = Files.readAllBytes(f);
            boolean toutNul = true, unNul = false;
            for (byte x : b) {
                if (x == 0) unNul = true; else toutNul = false;
            }
            if (toutNul) return true;
            if (!unNul || !texte(f)) return false;
            return !marqueUnicode(b);
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean texte(Path f) {
        String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
        int p = n.lastIndexOf('.');
        return p >= 0 && TEXTE.contains(n.substring(p + 1));
    }

    /** BOM UTF-16 (FF FE, FE FF) ou UTF-32 (FF FE 00 00, 00 00 FE FF) en tête. */
    private static boolean marqueUnicode(byte[] b) {
        int b0 = b.length > 0 ? b[0] & 0xff : -1, b1 = b.length > 1 ? b[1] & 0xff : -1;
        int b2 = b.length > 2 ? b[2] & 0xff : -1, b3 = b.length > 3 ? b[3] & 0xff : -1;
        if (b0 == 0xFF && b1 == 0xFE) return true;
        if (b0 == 0xFE && b1 == 0xFF) return true;
        return b0 == 0x00 && b1 == 0x00 && b2 == 0xFE && b3 == 0xFF;
    }
}
