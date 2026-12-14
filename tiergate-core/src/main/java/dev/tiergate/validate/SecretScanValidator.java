package dev.tiergate.validate;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Rejects output that looks like it contains a credential: private keys, cloud and
 * platform API keys, bearer tokens, JWTs, or hard-coded secret assignments.
 *
 * <p>The failure reason names the rule, never the matched text, so the secret is not
 * copied into logs or the ledger.
 *
 * <p>Pattern-based scanning has false negatives; this is a guard rail, not a guarantee.
 */
public final class SecretScanValidator implements Validator {

    private record Rule(String name, Pattern pattern) {
        Rule(String name, String regex) {
            this(name, Pattern.compile(regex));
        }
    }

    private static final List<Rule> RULES = List.of(
            new Rule("private key block",
                    "-----BEGIN (?:RSA |EC |DSA |OPENSSH |ENCRYPTED |PGP )?PRIVATE KEY(?: BLOCK)?-----"),
            new Rule("AWS access key id", "\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b"),
            new Rule("GitHub token", "\\b(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{22,})\\b"),
            new Rule("Slack token", "\\bxox[abposr]-[A-Za-z0-9-]{10,}"),
            new Rule("Google API key", "\\bAIza[0-9A-Za-z_-]{35}\\b"),
            new Rule("Stripe secret key", "\\b[sr]k_(?:live|test)_[A-Za-z0-9]{16,}\\b"),
            new Rule("sk- style API key", "\\bsk-[A-Za-z0-9_-]{20,}"),
            new Rule("JWT", "\\beyJ[A-Za-z0-9_-]{8,}\\.eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}"),
            new Rule("bearer token", "(?i)\\bauthorization:\\s*bearer\\s+[A-Za-z0-9._~+/=-]{16,}"),
            new Rule("hard-coded secret",
                    "(?i)\\b\\w*(?:api[_-]?key|secret|token|passw(?:or)?d)\\w*\\s*[:=]\\s*[\"'][^\"'\\s]{12,}[\"']"));

    @Override
    public Verdict validate(String output) {
        for (Rule rule : RULES) {
            if (rule.pattern().matcher(output).find()) {
                return Verdict.fail("possible secret: " + rule.name());
            }
        }
        return Verdict.ok();
    }
}
