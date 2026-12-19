package com.superagent.platform.user;

/** What a chosen password must look like: at least {@value #MIN_LENGTH} characters, letters and digits both present. */
public final class PasswordPolicy {
    public static final int MIN_LENGTH = 8;

    private PasswordPolicy() {
    }

    /** Throws {@link IllegalArgumentException} naming the field ({@code prefix}, e.g. "新密码") when it falls short. */
    public static void require(String password, String prefix) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw new IllegalArgumentException(prefix + "至少 " + MIN_LENGTH + " 位");
        }
        boolean letter = false;
        boolean digit = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isLetter(c)) {
                letter = true;
            } else if (Character.isDigit(c)) {
                digit = true;
            }
        }
        if (!letter || !digit) {
            throw new IllegalArgumentException(prefix + "需同时包含字母和数字");
        }
    }
}
