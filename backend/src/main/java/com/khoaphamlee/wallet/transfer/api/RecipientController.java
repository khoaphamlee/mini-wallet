package com.khoaphamlee.wallet.transfer.api;

import com.khoaphamlee.wallet.common.ratelimit.RateLimit;
import com.khoaphamlee.wallet.common.ratelimit.RateLimited;
import com.khoaphamlee.wallet.transfer.application.RecipientService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Lets a logged-in user check who they are about to send money to. */
@RestController
@RequestMapping("/api/v1/recipients")
public class RecipientController {

    private final RecipientService recipientService;

    public RecipientController(RecipientService recipientService) {
        this.recipientService = recipientService;
    }

    /**
     * In a URL, {@code +} means a space, so {@code ?phone=+84901234567} arrives as
     * {@code " 84901234567"}. The phone number is stripped before it is checked, so that also works.
     */
    @GetMapping("/lookup")
    @RateLimited(RateLimit.RECIPIENT_LOOKUP)
    public RecipientResponse lookup(@RequestParam String phone) {
        return RecipientResponse.from(recipientService.lookup(phone));
    }
}
