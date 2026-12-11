package com.superagent.core.usage;

import java.time.Instant;

/**
 * What a person's runs cost over a window, priced the way the usage page prices them (a reference price stands in
 * for a model the CLI left unpriced). Implemented where prices live, so a quota can read the same number as the page.
 */
public interface UsageSpend {

    double spend(String user, Instant from, Instant to);
}
