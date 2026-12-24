package fr.nylerp.launcher.skin;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * LE JOUEUR DANS LA SCÈNE — peint le petit guerrier de droite des mini-jeux avec n'importe quel skin, tel que Blender le rendrait.
 *
 * <p>Tout ce qui ne dépend pas du skin est calculé d'avance dans la scène 3D ({@code joueur_export.py}, {@code joueur_donnees.py}) :
 * les facettes déjà posées et projetées, le pixel du skin que porte chacune, la lumière qu'elle reçoit, et les voxels de la seconde
 * couche qui lui cacheraient le soleil. Il reste à choisir les facettes présentes, garder la plus proche en chaque point
 * (4 × 4 par pixel), l'éclairer, lisser comme Blender, puis ajouter le halo et l'étalonnage de la scène.
 *
 * <p>Aucun type JavaFX : la classe se vérifie seule, et travaille hors du fil d'affichage.
 */
public final class PeintreJoueur {

    /** Une image prête à poser : couleurs ARGB prémultipliées. */
    public record Peinture(int largeur, int hauteur, int[] pixels) { }

    private static final int F = 4, PLANCHE = 512, SANS_CASE = -32768, BANDES = 12;
    /** Sous 10 % d'opacité, le jeu ne dessine pas le pixel ; au-delà de 240, il est plein. */
    private static final int SEUIL = 26, PLEIN = 240;
    /** Seize niveaux d'opacité sur 4 × 4 points. */
    private static final int[] TRAME = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};
    /** Le lissage de Blender : une gaussienne de 0,426 pixel, coupée à 1,5 pixel. */
    private static final float[] LISSAGE = new float[3 * F];
    private static final float[] SRVB = new float[4097];
    /** Le halo de la scène : écart-type en pixels de la scène et part de chaque flou, seuil de clarté, puis teinte (force comprise). */
    private static final float[][] HALO = {{3.69f, 0.28f}, {11.06f, 0.26f}, {29.5f, 0.20f}, {73.75f, 0.15f}, {172.1f, 0.11f}};
    private static final float SEUIL_HALO = 0.85f;
    private static final float[] TEINTE_HALO = {0.30f, 0.246f, 0.198f};

    static {
        double somme = 0;
        for (int i = 0; i < LISSAGE.length; i++) {
            double d = (i - F + 0.5) / F - 0.5;
            somme += LISSAGE[i] = (float) Math.exp(-0.5 * d * d / (0.426 * 0.426));
        }
        for (int i = 0; i < LISSAGE.length; i++) LISSAGE[i] /= (float) somme;
        for (int i = 0; i < SRVB.length; i++) {
            double v = i / (double) (SRVB.length - 1);
            SRVB[i] = (float) (v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055);
        }
    }

    public final int largeur, hauteur;
    private final int nbFacettes, nbPeau;
    /** Cellule de la seconde couche → son pixel du skin, et le second pixel d'une arête (elle est pleine si les deux le sont). */
    private final short[] pixelCellule, secondPixel;
    private final short[] texel, cellule, voisine, dx, dy;
    private final short[][] x = new short[4][], y = new short[4][];
    private final short[] sommet, pied;
    private final float[][] w = new float[3][];
    private final short[] ombreFacette, ombreCellule, ombreMasque;
    private final long[] masques;
    /** Par facette et par canal : lumière du ciel, reflet, soleil ; puis la planche, par point : lumière et reflet. */
    private final float[][] ciel = new float[3][], reflet = new float[3][], soleil = new float[3][];
    private final float[][] plancheLumiere = new float[3][], plancheReflet = new float[3][];

    /**
     * @param donnees le fichier {@code joueur-*.bin}
     * @param planche les points de {@code joueur-*.jpg} (ARGB, 512 de large) : la lumière, puis le reflet en dessous
     */
    public PeintreJoueur(byte[] donnees, int[] planche) {
        ByteBuffer b = ByteBuffer.wrap(donnees);
        largeur = b.getInt();
        hauteur = b.getInt();
        int lignes = b.getInt(), nbCellules = b.getInt();
        nbFacettes = b.getInt();
        nbPeau = b.getInt();
        int nbOmbres = b.getInt();
        masques = new long[b.getInt()];
        float w0 = b.getFloat(), w1 = b.getFloat(), lumiereMax = b.getFloat(), refletMax = b.getFloat();
        float[] couleurSoleil = {b.getFloat(), b.getFloat(), b.getFloat()};
        for (int i = 0; i < masques.length; i++) masques[i] = b.getLong();
        pixelCellule = courts(b, nbCellules);
        secondPixel = courts(b, nbCellules);
        texel = courts(b, nbFacettes);
        cellule = courts(b, nbFacettes);
        voisine = courts(b, nbFacettes);
        for (int k = 0; k < 4; k++) x[k] = courts(b, nbFacettes);
        for (int k = 0; k < 4; k++) y[k] = courts(b, nbFacettes);
        sommet = y[0].clone();
        pied = y[0].clone();
        for (int k = 1; k < 4; k++)
            for (int i = 0; i < nbFacettes; i++) {
                if (y[k][i] < sommet[i]) sommet[i] = y[k][i];
                if (y[k][i] > pied[i]) pied[i] = y[k][i];
            }
        for (int k = 0; k < 3; k++) {
            short[] s = courts(b, nbFacettes);
            w[k] = new float[nbFacettes];
            for (int i = 0; i < nbFacettes; i++) w[k][i] = w0 + s[i] / 32767f * (w1 - w0);
        }
        dx = courts(b, nbFacettes);
        dy = courts(b, nbFacettes);
        ombreFacette = courts(b, nbOmbres);
        ombreCellule = courts(b, nbOmbres);
        ombreMasque = courts(b, nbOmbres);
        float[] lumiere = new float[256], eclat = new float[256];
        for (int i = 0; i < 256; i++) {
            float v = (float) Math.pow(i / 255.0, 2.2);
            lumiere[i] = v * lumiereMax;
            eclat[i] = v * refletMax;
        }
        for (int c = 0; c < 3; c++) ciel[c] = octets(b, lumiere);
        for (int c = 0; c < 3; c++) reflet[c] = octets(b, eclat);
        for (int i = b.position(), c = 0; c < 3; c++) {
            soleil[c] = new float[nbFacettes];
            for (int f = 0; f < nbFacettes; f++) soleil[c][f] = (donnees[i + f] & 255) / 255f * couleurSoleil[c];
        }
        int n = PLANCHE * lignes;
        for (int c = 0; c < 3; c++) {
            plancheLumiere[c] = new float[n];
            plancheReflet[c] = new float[n];
            for (int i = 0; i < n; i++) {
                plancheLumiere[c][i] = lumiere[planche[i] >> 16 - 8 * c & 255];
                plancheReflet[c][i] = eclat[planche[n + i] >> 16 - 8 * c & 255];
            }
        }
    }

    private static short[] courts(ByteBuffer b, int n) {
        short[] s = new short[n];
        b.asShortBuffer().get(s);
        b.position(b.position() + 2 * n);
        return s;
    }

    private float[] octets(ByteBuffer b, float[] table) {
        float[] v = new float[nbFacettes];
        for (int i = 0; i < nbFacettes; i++) v[i] = table[b.get() & 255];
        return v;
    }

    /**
     * Le personnage avec ce skin.
     *
     * @param skin    64 × 64 points ARGB, corps opaque (voir {@link Skin})
     * @param finesse taille voulue, 1 = celle de la scène
     */
    public Peinture peindre(int[] skin, double finesse) {
        int l = Math.max(1, (int) Math.round(largeur * finesse)), h = Math.max(1, (int) Math.round(hauteur * finesse));
        int[] opacite = opacites(skin);
        long[] ombre = ombres(opacite);
        float[][] couleur = couleurs(skin);
        float[] image = new float[l * h * 4];
        IntStream.range(0, BANDES).parallel().forEach(b -> bande(b * h / BANDES, (b + 1) * h / BANDES, l, h, opacite, ombre, couleur, image));
        halo(image, l, h);
        int[] sortie = new int[l * h];
        IntStream.range(0, h).parallel().forEach(m -> etalonner(m, l, image, sortie));
        return new Peinture(l, h, sortie);
    }

    /** Les lignes de pixels de {@code haute} à {@code basse}, en lumière linéaire. */
    private void bande(int haute, int basse, int l, int h, int[] opacite, long[] ombre, float[][] couleur, float[] image) {
        int larg = l * F, haut = h * F, premiere = Math.max(0, (haute - 1) * F), derniere = Math.min(haut, (basse + 1) * F);   // le lissage regarde un pixel plus loin
        short[] devant = placer(premiere, derniere, larg, haut, opacite);
        float[] ligne = new float[(larg + 2 * F) * 4], reduite = new float[l * 4];
        for (int j = premiere; j < derniere; j++) {
            int p = (j - premiere) * larg, gauche = p, droite = p + larg - 1;
            while (gauche < p + larg && devant[gauche] < 0) gauche++;
            if (gauche == p + larg) continue;
            while (devant[droite] < 0) droite--;
            Arrays.fill(ligne, 0);
            eclairer(j, gauche - p, droite - p, p, larg, haut, devant, ombre, couleur, ligne);
            int debut = Math.max(0, (gauche - p) / F - 1), fin = Math.min(l, (droite - p) / F + 2);
            lisser(ligne, debut, fin, reduite);
            for (int k = (j & 3) + 2 * F, m = j / F - 1; k >= 0; k -= F, m++)              // cette ligne de points compte dans trois lignes de pixels
                if (m >= haute && m < basse) verser(reduite, debut * 4, fin * 4, LISSAGE[k], image, m * l * 4);
        }
    }

    private int[] opacites(int[] skin) {
        int[] opacite = new int[pixelCellule.length];
        for (int c = 0; c < opacite.length; c++) {
            int o = skin[pixelCellule[c]] >>> 24;
            if (secondPixel[c] >= 0) o = Math.min(o, skin[secondPixel[c]] >>> 24);
            opacite[c] = o < SEUIL ? 0 : o > PLEIN ? 255 : o;
        }
        return opacite;
    }

    /** Pour chaque facette, les points que les voxels présents mettent à l'ombre. */
    private long[] ombres(int[] opacite) {
        long[] ombre = new long[nbFacettes];
        for (int i = 0; i < ombreFacette.length; i++) {
            int c = ombreCellule[i];
            if (c < 0 || opacite[c] == 255) ombre[ombreFacette[i]] |= masques[ombreMasque[i]];
        }
        return ombre;
    }

    /** Pour ces lignes de points, le numéro de la facette la plus proche, ou −1. */
    private short[] placer(int premiere, int derniere, int larg, int haut, int[] opacite) {
        float[] profondeur = new float[(derniere - premiere) * larg];
        short[] devant = new short[profondeur.length];
        Arrays.fill(devant, (short) -1);
        double ex = larg / 64.0 / largeur, ey = haut / 64.0 / hauteur;
        double[] px = new double[4], py = new double[4];
        for (int i = 0; i < nbFacettes; i++) {
            double yMin = sommet[i] * ey, yMax = pied[i] * ey;
            if (yMin >= derniere || yMax <= premiere) continue;
            int o = 255;
            if (i >= nbPeau) {
                o = opacite[cellule[i]];
                if (o == 0 || voisine[i] >= 0 && opacite[voisine[i]] == 255) continue;
            }
            for (int k = 0; k < 4; k++) {
                px[k] = x[k][i] * ex;
                py[k] = y[k][i] * ey;
            }
            double ux = px[1] - px[0], uy = py[1] - py[0], vx = px[3] - px[0], vy = py[3] - py[0], det = ux * vy - uy * vx;
            if (Math.abs(det) < 1e-9) continue;
            double a = w[1][i] - w[0][i], b = w[2][i] - w[0][i], wx = (a * vy - b * uy) / det, wy = (b * ux - a * vx) / det;
            for (int j = Math.max(premiere, (int) Math.ceil(yMin - 0.5)); j < derniere && j + 0.5 <= yMax; j++)
                tracer(i, o, j, (j - premiere) * larg, larg, px, py, w[0][i] + wy * (j + 0.5 - py[0]) + wx * (0.5 - px[0]), wx, profondeur, devant);
        }
        return devant;
    }

    /** Une ligne d'une facette ; elle est convexe, la ligne n'en croise qu'un morceau. {@code z} : la profondeur au premier point. */
    private static void tracer(int facette, int opacite, int j, int depart, int larg, double[] px, double[] py, double z, double wx, float[] profondeur, short[] devant) {
        double gauche = 0, droite = larg;
        for (int k = 0; k < 4; k++) {
            int n = k + 1 & 3;
            double ax = px[n] - px[k], ay = py[n] - py[k], c = ax * (j + 0.5 - py[k]);
            if (ay > 0) gauche = Math.max(gauche, px[k] + c / ay);
            else if (ay < 0) droite = Math.min(droite, px[k] + c / ay);
            else if (c > 0) droite = -1;
        }
        for (int m = (int) Math.ceil(gauche - 0.5), p = depart + m; m + 0.5 <= droite && m < larg; m++, p++) {
            float d = (float) (z + wx * m);
            if (d <= profondeur[p] || opacite < 255 && TRAME[(j & 3) * 4 + (m & 3)] * 16 >= opacite) continue;
            profondeur[p] = d;
            devant[p] = (short) facette;
        }
    }

    /** Couleurs du skin en lumière linéaire, un peu saturées comme les autres personnages de la scène ; en dernier, du blanc pour l'épée. */
    private static float[][] couleurs(int[] skin) {
        float[][] c = new float[3][4097];
        for (int i = 0; i < 4096; i++) {
            double r = (skin[i] >> 16 & 255) / 255.0, v = (skin[i] >> 8 & 255) / 255.0, b = (skin[i] & 255) / 255.0;
            double gris = 0.2126 * r + 0.7152 * v + 0.0722 * b;
            c[0][i] = lineaire(gris + (r - gris) * 1.06);
            c[1][i] = lineaire(gris + (v - gris) * 1.06);
            c[2][i] = lineaire(gris + (b - gris) * 1.06);
        }
        for (float[] canal : c) canal[4096] = 1;
        return c;
    }

    private static float lineaire(double v) {
        v = Math.max(0, Math.min(1, v));
        return (float) (v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4));
    }

    /** Les points d'une ligne, de {@code gauche} à {@code droite}, en couleur et opacité ; {@code ligne} a un pixel de marge de chaque côté. */
    private void eclairer(int j, int gauche, int droite, int depart, int larg, int haut, short[] devant, long[] ombre, float[][] couleur, float[] ligne) {
        double ex = larg / 64.0 / largeur, ey = haut / 64.0 / hauteur;
        int sourceY = (int) ((j + 0.5) * hauteur / haut), fAvant = -1, xAvant = -1;
        boolean ombreAvant = false;
        float r = 0, v = 0, b = 0;
        for (int i = gauche; i <= droite; i++) {
            int f = devant[depart + i];
            if (f < 0) continue;
            int sourceX = (2 * i + 1) * largeur / (2 * larg);
            boolean alOmbre = ombre[f] != 0 && cache(f, ombre[f], (i + 0.5) / ex, (j + 0.5) / ey);
            if (f != fAvant || sourceX != xAvant || alOmbre != ombreAvant) {               // plusieurs points de suite ont la même lumière
                boolean flanc = dx[f] == SANS_CASE;
                int p = flanc ? 0 : (sourceY + dy[f]) * PLANCHE + sourceX + dx[f];
                r = teinte(0, f, p, flanc, alOmbre, couleur);
                v = teinte(1, f, p, flanc, alOmbre, couleur);
                b = teinte(2, f, p, flanc, alOmbre, couleur);
                fAvant = f;
                xAvant = sourceX;
                ombreAvant = alOmbre;
            }
            int q = (i + F) * 4;
            ligne[q] = r;
            ligne[q + 1] = v;
            ligne[q + 2] = b;
            ligne[q + 3] = 1;
        }
    }

    private float teinte(int c, int f, int p, boolean flanc, boolean alOmbre, float[][] couleur) {
        float lumiere = flanc ? alOmbre ? ciel[c][f] : ciel[c][f] + soleil[c][f]
                : alOmbre ? Math.min(plancheLumiere[c][p], ciel[c][f]) : plancheLumiere[c][p];
        return couleur[c][texel[f]] * lumiere + (flanc ? reflet[c][f] : plancheReflet[c][p]);
    }

    /** Un voxel cache-t-il le soleil en ce point de la facette (repéré comme ses coins, en 64ᵉ de pixel de la scène) ? */
    private boolean cache(int f, long ombre, double qx, double qy) {
        double x0 = x[0][f], y0 = y[0][f], ux = x[1][f] - x0, uy = y[1][f] - y0, vx = x[3][f] - x0, vy = y[3][f] - y0, det = ux * vy - uy * vx;
        int a = (int) (((qx - x0) * vy - (qy - y0) * vx) / det * 8), b = (int) (((qy - y0) * ux - (qx - x0) * uy) / det * 8);
        return (ombre >>> (Math.max(0, Math.min(7, b)) * 8 + Math.max(0, Math.min(7, a))) & 1) != 0;
    }

    /** Le lissage dans la largeur : quatre points et leurs voisins font un pixel. */
    private static void lisser(float[] ligne, int debut, int fin, float[] reduite) {
        for (int i = debut; i < fin; i++) {
            float r = 0, v = 0, b = 0, o = 0;
            for (int k = 0, q = i * F * 4; k < LISSAGE.length; k++, q += 4) {
                float g = LISSAGE[k];
                r += g * ligne[q];
                v += g * ligne[q + 1];
                b += g * ligne[q + 2];
                o += g * ligne[q + 3];
            }
            reduite[i * 4] = r;
            reduite[i * 4 + 1] = v;
            reduite[i * 4 + 2] = b;
            reduite[i * 4 + 3] = o;
        }
    }

    private static void verser(float[] reduite, int debut, int fin, float part, float[] image, int depart) {
        for (int i = debut; i < fin; i++) image[depart + i] += part * reduite[i];
    }

    private static void etalonner(int m, int l, float[] image, int[] sortie) {
        float[] rvb = new float[3];
        for (int i = m * l; i < (m + 1) * l; i++) {
            float o = image[i * 4 + 3];
            if (o < 0.002f) continue;
            for (int c = 0; c < 3; c++) rvb[c] = image[i * 4 + c] / o;
            etalonner(rvb);
            float a = borner(o) * 255;
            sortie[i] = (int) (a + 0.5f) << 24 | (int) (rvb[0] * a + 0.5f) << 16 | (int) (rvb[1] * a + 0.5f) << 8 | (int) (rvb[2] * a + 0.5f);
        }
    }

    /**
     * Ce qui est très clair déborde en lueur sur le reste du personnage : cinq flous additionnés. Chacun se calcule sur une image
     * réduite dont une case vaut son écart-type ; la réduction et l'interpolation font le quart du flou, le noyau fait le reste.
     */
    private void halo(float[] image, int l, int h) {
        float[] clair = new float[l * h * 3];
        for (int i = 0; i < l * h; i++) {
            float o = image[i * 4 + 3];
            if (o < 0.002f) continue;
            float exces = ((0.2126f * image[i * 4] + 0.7152f * image[i * 4 + 1] + 0.0722f * image[i * 4 + 2]) / o - SEUIL_HALO) / SEUIL_HALO;
            if (exces <= 0) continue;
            float part = exces * exces / (1 + exces * exces);
            for (int c = 0; c < 3; c++) clair[i * 3 + c] = image[i * 4 + c] * part * TEINTE_HALO[c];
        }
        final int bord = 4;
        float[] noyau = new float[7];
        for (float[] flou : HALO) {
            double sigma = flou[0] * l / largeur;
            int pas = Math.max(1, (int) Math.round(sigma)), gl = l / pas + 2 * bord + 2, gh = h / pas + 2 * bord + 2;
            float[] cases = new float[gl * gh * 3], passe = new float[cases.length];
            for (int j = 0, i = 0; j < h; j++)
                for (int a = 0; a < l; a++, i += 3) {
                    if (clair[i + 1] == 0) continue;
                    int p = ((j / pas + bord) * gl + a / pas + bord) * 3;
                    for (int c = 0; c < 3; c++) cases[p + c] += clair[i + c];
                }
            double variance = Math.max(0.05, sigma * sigma / (pas * pas) - 0.25), somme = 0;
            for (int k = 0; k < 7; k++) somme += noyau[k] = (float) Math.exp(-(k - 3) * (k - 3) / (2 * variance));
            for (int k = 0; k < 7; k++) noyau[k] *= (float) (Math.sqrt(flou[1]) / pas / somme);
            flouter(cases, passe, 3, noyau);
            flouter(passe, cases, gl * 3, noyau);
            for (int j = 0, q = 0; j < h; j++) {
                float y = (j + 0.5f) / pas - 0.5f + bord, fy = y - (int) y;
                for (int a = 0; a < l; a++, q += 4) {
                    float o = image[q + 3];
                    if (o < 0.002f) continue;
                    float x = (a + 0.5f) / pas - 0.5f + bord, fx = x - (int) x;
                    int p = ((int) y * gl + (int) x) * 3, d = p + gl * 3;
                    for (int c = 0; c < 3; c++)
                        image[q + c] += o * ((cases[p + c] * (1 - fx) + cases[p + 3 + c] * fx) * (1 - fy) + (cases[d + c] * (1 - fx) + cases[d + 3 + c] * fx) * fy);
                }
            }
        }
    }

    /** Un flou de sept cases dans une direction ({@code saut} : l'écart entre deux voisines). */
    private static void flouter(float[] de, float[] vers, int saut, float[] noyau) {
        Arrays.fill(vers, 0);
        for (int p = 3 * saut; p < de.length - 3 * saut; p++) {
            float v = 0;
            for (int k = 0; k < 7; k++) v += noyau[k] * de[p + (k - 3) * saut];
            vers[p] = v;
        }
    }

    /** L'étalonnage de la scène (courbe filmique, contraste, tons, vibrance) ; l'exposition est déjà dans la lumière. */
    private static void etalonner(float[] c) {
        float lum = max(lum(c), 1e-6f), m = courbe(lum), haut = 0;
        for (int i = 0; i < 3; i++) haut = max(haut, c[i] * m / lum);
        float t = borner((haut - 1) / max(haut - m, 1e-6f));
        for (int i = 0; i < 3; i++) {
            float y = SRVB[(int) (borner(c[i] * m / lum * (1 - t) + courbe(max(0, c[i])) * t) * (SRVB.length - 1) + 0.5f)] - 0.42f;
            c[i] = borner(0.42f + y * 1.26f - 0.26f * y * y * y * 2.2f);
        }
        lum = lum(c);
        float ombres = (1 - lum) * (1 - lum), lumieres = lum * lum;
        c[0] += -0.006f * ombres + 0.03f * lumieres;
        c[1] += 0.012f * lumieres;
        c[2] += 0.030f * ombres - 0.012f * lumieres;
        lum = lum(c);
        haut = max(c[0], max(c[1], c[2]));
        float bas = -max(-c[0], max(-c[1], -c[2]));
        float vibrance = 1 + 0.40f * (1 - (haut - bas) / (haut + 1e-6f));
        for (int i = 0; i < 3; i++) c[i] = borner(lum + (c[i] - lum) * vibrance);
    }

    private static float courbe(float v) {
        v /= 1.2f;
        return v * (2.51f * v + 0.03f) / (v * (2.43f * v + 0.59f) + 0.14f);
    }

    private static float lum(float[] c) { return 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]; }

    private static float max(float a, float b) { return a > b ? a : b; }

    private static float borner(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
}
