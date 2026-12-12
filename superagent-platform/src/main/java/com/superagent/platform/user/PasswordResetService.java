package com.superagent.platform.user;

import com.superagent.core.tenant.TenantContext;
import com.superagent.core.user.UserStore;
import org.springframework.stereotype.Service;

/**
 * Forgot password: the same SMS code as phone sign-in proves the number belongs to the person, then they choose a new
 * password. Nothing here says whether the number is registered — a wrong or unknown one fails the same way.
 */
@Service
public class PasswordResetService {

    private final PhoneLoginService phoneLogin;
    private final UserService users;

    public PasswordResetService(PhoneLoginService phoneLogin, UserService users) {
        this.phoneLogin = phoneLogin;
        this.users = users;
    }

    public void reset(String phone, String code, String next) {
        UserStore.PhoneAccount account = phoneLogin.verifyCode(phone, code);
        TenantContext.run(account.companyId(), () -> users.resetPassword(account.user().id(), next));
    }
}
