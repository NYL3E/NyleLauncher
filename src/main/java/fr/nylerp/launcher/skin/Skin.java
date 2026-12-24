package fr.nylerp.launcher.skin;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.UUID;

/**
 * Un skin remis en forme comme le fait Minecraft 1.21.1 : 64 × 64 points ARGB, le corps toujours opaque.
 *
 * @param points    ligne par ligne, depuis le haut
 * @param brasFins  bras de 3 pixels (« slim ») au lieu de 4
 */
public record Skin(int[] points, boolean brasFins) {

    private static final int COTE = 64;
    /** Un ancien skin (64 × 32) n'a qu'une jambe et qu'un bras : le jeu les recopie en miroir (x, y, déplacement x, y, largeur, hauteur). */
    private static final int[][] MIROIRS = {{4, 16, 16, 32, 4, 4}, {8, 16, 16, 32, 4, 4}, {0, 20, 24, 32, 4, 12}, {4, 20, 16, 32, 4, 12},
            {8, 20, 8, 32, 4, 12}, {12, 20, 16, 32, 4, 12}, {44, 16, -8, 32, 4, 4}, {48, 16, -8, 32, 4, 4}, {40, 20, 0, 32, 4, 12},
            {44, 20, -8, 32, 4, 12}, {48, 20, -16, 32, 4, 12}, {52, 20, -8, 32, 4, 12}};
    /** Les 18 skins d'origine, dans l'ordre du jeu (les neuf premiers ont les bras fins). */
    private static final String[] ORIGINE = {"alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri"};

    /**
     * @param fins ce que déclare le compte ; un skin dessiné pour des bras fins l'est de toute façon (la quatrième colonne est vide)
     * @throws IOException si ce n'est pas une image de 64 × 64 ou 64 × 32
     */
    public static Skin lire(byte[] png, boolean fins) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        if (image == null || image.getWidth() != COTE || image.getHeight() != COTE && image.getHeight() != COTE / 2) throw new IOException("ce n'est pas un skin");
        int[] p = new int[COTE * COTE];
        image.getRGB(0, 0, COTE, image.getHeight(), p, 0, COTE);
        if (image.getHeight() == COTE / 2) {
            for (int[] m : MIROIRS)
                for (int y = 0; y < m[5]; y++)
                    for (int x = 0; x < m[4]; x++)
                        p[(m[1] + m[3] + y) * COTE + m[0] + m[2] + m[4] - 1 - x] = p[(m[1] + y) * COTE + m[0] + x];
            if (transparents(p, 32, 0, 32, 32) == 0)                                         // un chapeau entièrement plein n'en est pas un
                for (int y = 0; y < 32; y++) for (int x = 32; x < COTE; x++) p[y * COTE + x] &= 0xFFFFFF;
        } else if (transparents(p, 54, 20, 2, 12) + transparents(p, 46, 52, 2, 12) >= 36) {
            fins = true;
        }
        opaque(p, 0, 0, 32, 16);
        opaque(p, 0, 16, COTE, 16);
        opaque(p, 16, 48, 32, 16);
        return new Skin(p, fins);
    }

    /** Le skin que le jeu donne à ce joueur quand il n'en a pas. */
    public static Skin origine(UUID joueur) throws IOException {
        int n = Math.floorMod(joueur.hashCode(), 2 * ORIGINE.length);
        boolean fins = n < ORIGINE.length;
        try (InputStream in = Skin.class.getResourceAsStream("/skins/" + (fins ? "fin/" : "classique/") + ORIGINE[n % ORIGINE.length] + ".png")) {
            return lire(in.readAllBytes(), fins);
        }
    }

    /** La tête vue de face, 8 × 8 points opaques : le visage, puis le chapeau par-dessus, selon son opacité. */
    public int[] tete() {
        int[] tete = new int[64];
        for (int n = 0; n < tete.length; n++) {
            int i = (8 + n / 8) * COTE + 8 + n % 8, visage = points[i], chapeau = points[i + 32], o = chapeau >>> 24, c = 0xFF;
            for (int d = 16; d >= 0; d -= 8) c = c << 8 | ((chapeau >> d & 255) * o + (visage >> d & 255) * (255 - o) + 127) / 255;
            tete[n] = c;
        }
        return tete;
    }

    /** Deux skins aux mêmes points sont le même skin. */
    @Override public boolean equals(Object o) { return o instanceof Skin s && brasFins == s.brasFins && Arrays.equals(points, s.points); }

    @Override public int hashCode() { return Arrays.hashCode(points); }

    private static int transparents(int[] p, int x, int y, int l, int h) {
        int n = 0;
        for (int j = y; j < y + h; j++) for (int i = x; i < x + l; i++) if (p[j * COTE + i] >>> 24 < 128) n++;
        return n;
    }

    private static void opaque(int[] p, int x, int y, int l, int h) {
        for (int j = y; j < y + h; j++) for (int i = x; i < x + l; i++) p[j * COTE + i] |= 0xFF000000;
    }
}
