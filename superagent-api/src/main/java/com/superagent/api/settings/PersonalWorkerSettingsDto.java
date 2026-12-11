package com.superagent.api.settings;

/**
 * The company's rules for its employees' own computers: {@code allowed}, whether they may connect one (on by default);
 * {@code offlineWaitMinutes}, how long a task waits for an employee's computer before it runs in the cloud (0: for
 * good; null when saving: unchanged). Each employee may set their own. {@code defaultRunOn}: where employees' runs go
 * until they choose for an agent, {@code cloud} or {@code my_computer} (null when saving: unchanged). {@code companyPays}:
 * whether runs on a computer's own CLI sign-in are the company's spend, priced and counted like any other (on by
 * default; null when saving: unchanged). {@code localAllowed}: whether the Worker this server runs takes work (on by
 * default, so a single-machine install runs everything here; off: only Workers registered from other machines).
 */
public record PersonalWorkerSettingsDto(boolean allowed, Integer offlineWaitMinutes, String defaultRunOn, Boolean companyPays,
                                        Boolean localAllowed) {

    public PersonalWorkerSettingsDto(boolean allowed, Integer offlineWaitMinutes) {
        this(allowed, offlineWaitMinutes, null, null, null);
    }
}
