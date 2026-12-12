package com.superagent.platform.user;

import com.superagent.core.user.User;
import com.superagent.core.user.UserSource;
import com.superagent.core.user.UserStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Forgot password: nothing happens until the SMS code proves the phone belongs to the account. */
class PasswordResetServiceTest {

    private final PhoneLoginService phoneLogin = mock(PhoneLoginService.class);
    private final UserService users = mock(UserService.class);
    private final PasswordResetService service = new PasswordResetService(phoneLogin, users);

    @Test
    void resetsOnlyAfterTheCodeIsVerified() {
        User user = new User("u1", "ada", "Ada", Set.of("USER"), true, null, "+8613800000001", null,
                UserSource.LOCAL, Instant.now(), Instant.now());
        when(phoneLogin.verifyCode("+8613800000001", "123456"))
                .thenReturn(new UserStore.PhoneAccount("acme", user));

        service.reset("+8613800000001", "123456", "NewPass#1");

        verify(users).resetPassword("u1", "NewPass#1");
    }

    @Test
    void aWrongCodeResetsNothing() {
        when(phoneLogin.verifyCode("+8613800000001", "000000"))
                .thenThrow(new IllegalArgumentException("验证码错误"));

        assertThatThrownBy(() -> service.reset("+8613800000001", "000000", "NewPass#1"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(users, never()).resetPassword(any(), any());
    }
}
