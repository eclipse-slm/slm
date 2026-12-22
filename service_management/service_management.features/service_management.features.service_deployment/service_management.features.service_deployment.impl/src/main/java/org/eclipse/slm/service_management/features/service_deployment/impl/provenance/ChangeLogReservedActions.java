package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Actions only the SLM itself writes to the change log; external writers (modules, devices) are refused. */
public final class ChangeLogReservedActions {

    public static final Set<String> ACTIONS =
            Set.of("DEPLOY", "UPDATE", "UNDEPLOY", "ROLLBACK", "VERIFICATION", "LOG_PRUNED", "ACCESS_CHANGED");

    /** Control and format characters (e.g. zero-width space): invisible, so an action must not differ only by them. */
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}&&[^\\s]]");

    private static final Pattern SEPARATORS = Pattern.compile("[\\s_.-]+");

    private ChangeLogReservedActions() {
    }

    /**
     * Whether the action is a reserved one or only a different spelling of it: letter case, surrounding whitespace,
     * another separator ("log-pruned"), compatibility forms (full-width letters) and invisible characters do not matter.
     */
    public static boolean isReserved(String action) {
        return action != null && ACTIONS.contains(normalize(action));
    }

    private static String normalize(String action) {
        var visible = INVISIBLE.matcher(Normalizer.normalize(action, Normalizer.Form.NFKC)).replaceAll("");
        return SEPARATORS.matcher(visible.strip()).replaceAll("_").toUpperCase(Locale.ROOT);
    }
}
