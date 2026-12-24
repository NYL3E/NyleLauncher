package fr.nylerp.launcher.skin;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;

/** Outil de contrôle, à la main : {@code EssaiPeintre <dossier joueur-*> <skin.png> <fins : true|false> <finesse> <sortie.png>}. */
public final class EssaiPeintre {
    public static void main(String[] a) throws Exception {
        Skin skin = Skin.lire(Files.readAllBytes(Path.of(a[1])), Boolean.parseBoolean(a[2]));
        String modele = skin.brasFins() ? "fin" : "classique";
        long t = System.nanoTime();
        BufferedImage j = ImageIO.read(new File(a[0], "joueur-" + modele + ".jpg"));
        PeintreJoueur peintre = new PeintreJoueur(Files.readAllBytes(Path.of(a[0], "joueur-" + modele + ".bin")),
                j.getRGB(0, 0, j.getWidth(), j.getHeight(), null, 0, j.getWidth()));
        System.out.printf("données lues en %d ms%n", (System.nanoTime() - t) / 1_000_000);
        PeintreJoueur.Peinture p = null;
        var horloge = ManagementFactory.getThreadMXBean();                          // le temps du processeur ne dépend pas de la charge de la machine
        for (int i = 0; i < 12; i++) {
            t = System.nanoTime();
            long c = horloge.getCurrentThreadCpuTime();
            p = peintre.peindre(skin.points(), Double.parseDouble(a[3]));
            System.out.printf("%s peint en %d ms, dont %d ms de processeur%n", i == 0 ? "premier" : "suivant", (System.nanoTime() - t) / 1_000_000, (horloge.getCurrentThreadCpuTime() - c) / 1_000_000);
        }
        BufferedImage pre = new BufferedImage(p.largeur(), p.hauteur(), BufferedImage.TYPE_INT_ARGB_PRE);
        pre.getRaster().setDataElements(0, 0, p.largeur(), p.hauteur(), p.pixels());
        BufferedImage b = new BufferedImage(p.largeur(), p.hauteur(), BufferedImage.TYPE_INT_ARGB);
        b.setRGB(0, 0, p.largeur(), p.hauteur(), pre.getRGB(0, 0, p.largeur(), p.hauteur(), null, 0, p.largeur()), 0, p.largeur());
        ImageIO.write(b, "png", new File(a[4]));
    }
}
