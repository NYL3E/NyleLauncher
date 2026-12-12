package fr.nylerp.launcher.launch;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Ce que le launcher dit au joueur quand le jeu s'arrête anormalement (owner 12/12/2026 : un joueur ne voyait
 * « rien du tout », le launcher était déjà rangé et le jeu mourait après la 4e seconde).
 *
 * <p><b>Critère</b> : code de sortie différent de 0. C'est le seul signal que le launcher observe à coup sûr sur
 * Windows, macOS et Linux : un joueur qui quitte le jeu (menu ou croix de la fenêtre) rend 0 ; un plantage de
 * Minecraft (rapport de plantage), une erreur fatale de la JVM ({@code hs_err_pid}), un manque de mémoire, un
 * processus tué (gestionnaire des tâches, antivirus) rendent autre chose.
 *
 * <p><b>Sources</b>, de la plus parlante à la moins parlante : un {@code hs_err_pid*.log} puis un
 * {@code crash-reports/*.txt} plus récents que le lancement, enfin la FIN de la sortie du jeu tenue par le launcher,
 * dont on ne garde que les lignes qui ne sont pas des INFO/DEBUG du jeu (un journal normal contient « OpenGL
 * Vendor » en INFO : analysé en entier, il ferait toujours accuser la carte graphique).
 */
public record FinDuJeu(int code, String titre, String message, Path dossier, String fichier) {

    /** Octets lus à la fin de la sortie du jeu. */
    static final int FIN_OCTETS = 64 * 1024;
    /** Lignes non-INFO gardées à la fin de la sortie. */
    static final int FIN_LIGNES = 60;

    private static final Pattern LIGNE_BANALE =
            Pattern.compile("^\\[[0-9:.]+\\] \\[[^\\]]*/(INFO|DEBUG|TRACE)\\]:.*");

    /**
     * La fin à montrer, ou {@code null} quand il n'y a rien à dire (code 0 : le joueur a fermé le jeu).
     *
     * @param sortie     fichier où le launcher a redirigé la sortie du jeu
     * @param dossierJeu dossier de jeu (où la JVM écrit {@code hs_err_pid*.log}, Minecraft {@code crash-reports/})
     * @param debutMs    heure du lancement : seuls les fichiers écrits depuis comptent
     */
    public static FinDuJeu analyser(int code, Path sortie, Path dossierJeu, long debutMs) {
        if (code == 0) return null;
        Path hsErr = plusRecent(dossierJeu, "hs_err_pid", ".log", debutMs).orElse(null);
        Path rapport = plusRecent(dossierJeu.resolve("crash-reports"), "crash-", ".txt", debutMs).orElse(null);

        String conseil = null;
        if (hsErr != null) conseil = DiagnosticCrash.conseil(debut(hsErr, 60) + "\nhs_err_pid", code);
        if (conseil == null && rapport != null) conseil = DiagnosticCrash.conseil(enTeteRapport(rapport), code);
        String fin = finUtile(sortie);
        if (conseil == null && !fin.isBlank()) conseil = DiagnosticCrash.conseil(fin, code);

        String message;
        if (conseil != null) {
            message = conseil;
        } else if (rapport != null) {
            String detail = DiagnosticCrash.ligneParlante(enTeteRapport(rapport));
            message = "Le jeu a planté (code " + code + ") et a écrit un rapport de plantage. Relance-le ; si ça "
                    + "recommence, envoie ce rapport au staff sur Discord."
                    + (detail.isBlank() ? "" : " Détail : " + detail);
        } else {
            boolean chargement = !contient(sortie, "Sound engine started");
            message = (chargement ? "Le jeu s'est arrêté pendant le chargement" : "Le jeu s'est arrêté")
                    + " (code " + code + "), sans dire pourquoi. Relance-le ; si ça recommence, "
                    + "envoie le fichier ci-dessous au staff sur Discord.";
        }
        Path aJoindre = hsErr != null ? hsErr : rapport != null ? rapport : sortie;
        return new FinDuJeu(code, "Le jeu s'est arrêté", message,
                aJoindre.toAbsolutePath().getParent(), aJoindre.getFileName().toString());
    }

    /** Le fichier {@code prefixe…suffixe} le plus récent du dossier, écrit depuis {@code depuisMs} (2 s de marge). */
    static Optional<Path> plusRecent(Path dossier, String prefixe, String suffixe, long depuisMs) {
        if (!Files.isDirectory(dossier)) return Optional.empty();
        try (Stream<Path> l = Files.list(dossier)) {
            return l.filter(p -> {
                        String n = p.getFileName().toString();
                        return n.startsWith(prefixe) && n.endsWith(suffixe) && Files.isRegularFile(p);
                    })
                    .filter(p -> modifie(p) >= depuisMs - 2_000)
                    .max(Comparator.comparingLong(FinDuJeu::modifie));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static long modifie(Path p) {
        try { return Files.getLastModifiedTime(p).toMillis(); } catch (IOException e) { return 0; }
    }

    /** Les lignes non banales de la fin de la sortie du jeu (au plus {@link #FIN_LIGNES}). */
    static String finUtile(Path sortie) {
        List<String> gardees = new ArrayList<>();
        for (String l : lireFin(sortie).split("\r?\n")) {
            if (!l.isBlank() && !LIGNE_BANALE.matcher(l).matches()) gardees.add(l);
        }
        int de = Math.max(0, gardees.size() - FIN_LIGNES);
        return String.join("\n", gardees.subList(de, gardees.size()));
    }

    /** Description et exception d'un rapport de plantage, sans la partie « System Details » (qui cite OpenGL). */
    static String enTeteRapport(Path rapport) {
        StringBuilder sb = new StringBuilder();
        for (String l : debut(rapport, 120).split("\r?\n")) {
            if (l.startsWith("-- ")) break;
            if (!l.trim().startsWith("at ")) sb.append(l).append('\n');
        }
        return sb.toString();
    }

    private static String debut(Path f, int lignes) {
        try (Stream<String> s = Files.lines(f, StandardCharsets.ISO_8859_1)) {
            return String.join("\n", s.limit(lignes).toList());
        } catch (Exception e) {
            return "";
        }
    }

    /** La fin du fichier (jamais tout : la sortie d'une longue partie pèse des dizaines de mégaoctets). */
    static String lireFin(Path f) {
        if (f == null || !Files.isRegularFile(f)) return "";
        try (RandomAccessFile r = new RandomAccessFile(f.toFile(), "r")) {
            long taille = r.length();
            int n = (int) Math.min(taille, FIN_OCTETS);
            byte[] b = new byte[n];
            r.seek(taille - n);
            r.readFully(b);
            // Sortie écrite dans la page de codes du système : lecture tolérante, jamais d'échec.
            return new String(b, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean contient(Path f, String texte) {
        if (f == null || !Files.isRegularFile(f)) return false;
        try (Stream<String> s = Files.lines(f, StandardCharsets.ISO_8859_1)) {
            return s.anyMatch(l -> l.contains(texte));
        } catch (Exception e) {
            return false;
        }
    }
}
