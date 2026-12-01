package com.resalemarket.auth.twostep;

import com.resalemarket.common.exception.ApiException;
import com.resalemarket.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/** An administrator must switch two-step sign-in on before the administration area opens; the web app sends them to the setup page. */
public class TwoStepRequiredException extends ApiException {

    public TwoStepRequiredException() {
        super(HttpStatus.FORBIDDEN, ErrorCode.TWO_STEP_REQUIRED,
                "Administrators must turn on two-step sign-in before using the administration area.");
    }
}
