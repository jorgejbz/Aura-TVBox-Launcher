package com.jajua.aura;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a sentence said to the remote means. No Android here, so it can be tried on a computer.
 *
 * Google writes down what it hears, not the names of these apps: "Xuper TV" comes as "super tv", "Stremio" as
 * "el premio" (heard on the box, 2026-12-28). So names are compared by how they sound in Spanish.
 */
final class VoiceCommands {
    static final int GOOGLE = 0, APP = 1, FAVORITE = 2, HOME = 3, SETTINGS = 4, NETWORK = 5, HELP = 6, TUTORIALS = 7, LIVE_TV = 8,
            FILES = 9, KEYS = 10, SYSTEM = 11, REVIEW = 12;

    /** How alike a name must sound (0-1): less is asked after "abre…". */
    private static final double ALIKE_OPEN = 0.66, ALIKE_ALONE = 0.86;

    private static final Pattern OPEN = Pattern.compile("^(?:por favor )?(?:quiero (?:ver|abrir|entrar)|puedes abrir|ver|"
            + "abre|abreme|abrir|abra|abran|habre|pon|ponme|poner|inicia|iniciar|ejecuta|entra|entrar|ve|ir)\\b ?"
            + "(?:(?:a|al|en|el|la|los|las|app|aplicacion|de)\\b ?)*");
    private static final String[] ORDINALS = {"primer", "segund", "tercer", "cuart", "quint", "sext", "septim", "octav"};

    final int what;
    /** APP: position in the list of names. FAVORITE: position in Favoritas. */
    final int index;

    private VoiceCommands(int what, int index) {
        this.what = what;
        this.index = index;
    }

    /** The first of the sentences (Google's guesses, best first) that Aura understands; else GOOGLE. */
    static VoiceCommands understand(List<String> heard, List<String> names) {
        for (String h : heard) {
            VoiceCommands c = understand(h, names);
            if (c.what != GOOGLE) return c;
        }
        return new VoiceCommands(GOOGLE, -1);
    }

    static VoiceCommands understand(String heard, List<String> names) {
        String s = plain(heard);
        if (s.matches(".*\\bno (me )?(funciona|carga|sirve|abre|jala)n?\\b.*")) return new VoiceCommands(HELP, -1);
        Matcher m = OPEN.matcher(s);
        boolean open = m.find();
        String rest = (open ? s.substring(m.end()) : s).trim();
        if (rest.isEmpty()) return new VoiceCommands(GOOGLE, -1);
        if (rest.contains("favorit")) {
            for (int i = 0; i < ORDINALS.length; i++) {
                if (rest.matches(".*\\b" + ORDINALS[i] + "[oa]?\\b.*")) return new VoiceCommands(FAVORITE, i);
            }
        }
        if (rest.matches("(pantalla de |menu de )?(inicio|principal)|pantalla principal")) return new VoiceCommands(HOME, -1);
        if (rest.matches("(ajustes|configuracion)( de la (caja|tele|tv))?")) return new VoiceCommands(SETTINGS, -1);
        if (rest.matches("(ajustes de |configuracion de )?(red|wifi|wi fi|internet)")) return new VoiceCommands(NETWORK, -1);
        if (rest.matches("tutorial(es)?|guia( de uso)?")) return new VoiceCommands(TUTORIALS, -1);

        if (rest.matches("(mis |(administrador|gestor|explorador) de )?(archivos?|carpetas?|documentos)")) return new VoiceCommands(FILES, -1);
        if (rest.matches("botones( del control)?")) return new VoiceCommands(KEYS, -1);
        if (rest.matches("(informacion (del |de la )?)?(sistema|caja|tv ?box)|informacion")) return new VoiceCommands(SYSTEM, -1);
        if (rest.matches("(revision|revisar|revisa|actualizar|actualiza)( de)?( las| mis)? (apps?|aplicaci(on|ones))")) {
            return new VoiceCommands(REVIEW, -1);
        }

        if (rest.matches("(tv|tele|television|te ve|canales)( (en|de) (vivo|television|tv|tele))?")) {
            return new VoiceCommands(LIVE_TV, -1);
        }

        String said = sound(rest);
        double best = 0;
        int which = -1;
        for (int i = 0; i < names.size(); i++) {
            double k = alike(said, sound(plain(names.get(i))));
            if (k > best) { // Equal: the first one, which is the favourite.
                best = k;
                which = i;
            }
        }
        return best >= (open ? ALIKE_OPEN : ALIKE_ALONE) ? new VoiceCommands(APP, which) : new VoiceCommands(GOOGLE, -1);
    }

    /** What to look for: without "busca…" in front or a full stop behind. Keeps accents and ñ. */
    static String title(String heard) {
        String s = heard.trim().replaceAll("(?i)^(busca|buscar|búscame|buscame)\\s+(?=\\S)", "").replaceAll("[.¿?¡!]+$", "");
        return s.isEmpty() ? heard.trim() : s;
    }

    /** Lower case, no accents or signs, one space between words. */
    static String plain(String s) {
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** The name as it sounds, without spaces: "xuper x1x" and "super equis uno equis" give the same. */
    static String sound(String plain) {
        String s = " " + plain + " ";
        s = s.replaceAll(" equis(?= )", " x").replaceAll(" uno?(?= )", " 1")
                .replaceAll(" (ge|g|je|j) ?(eme|m)(?= )", " gm").replaceAll(" jm(?= )", " gm")
                .replaceAll(" (te ?ve|ti ?vi|television|tele)(?= )(?! latin)", " tv")
                .replaceAll(" google play( store)?(?= )| tienda( de (apps|aplicaciones))?(?= )", " play store");
        s = s.replace(" ", "");
        return s.replace("qu", "k").replaceAll("c(?=[ei])", "s").replace("ch", "s").replace("sh", "s").replace("c", "k")
                .replace("z", "s").replace("x", "s").replace("v", "b").replace("ll", "y").replace("h", "")
                .replaceAll("^es(?=[tpk])", "s").replaceAll("(.)\\1+", "$1");
    }

    private static double alike(String a, String b) {
        int max = Math.max(a.length(), b.length());
        if (max == 0) return 0;
        int[] row = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) row[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int corner = row[0];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int up = row[j];
                row[j] = Math.min(Math.min(row[j] + 1, row[j - 1] + 1), corner + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                corner = up;
            }
        }
        return 1 - (double) row[b.length()] / max;
    }
}
