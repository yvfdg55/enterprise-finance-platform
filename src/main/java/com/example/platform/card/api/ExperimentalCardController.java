package com.example.platform.card.api;

import java.util.UUID;

import com.example.platform.card.application.ExperimentalCardService;
import com.example.platform.card.application.IssueExperimentalCardCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/cards")
public class ExperimentalCardController {
    private final ExperimentalCardService cards;

    public ExperimentalCardController(ExperimentalCardService cards) { this.cards = cards; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ExperimentalCardResponse issue(@Valid @RequestBody IssueExperimentalCardRequest request) {
        return ExperimentalCardResponse.from(cards.issue(new IssueExperimentalCardCommand(request.customerAccountId(),
                request.cardType(), request.currencyCode(), request.idempotencyKey())));
    }

    @GetMapping("/{cardId}")
    public ExperimentalCardResponse get(@PathVariable UUID cardId) {
        return ExperimentalCardResponse.from(cards.get(cardId));
    }

    @PostMapping("/{cardId}/freeze")
    public ExperimentalCardResponse freeze(@PathVariable UUID cardId, @RequestParam String reasonCode) {
        return ExperimentalCardResponse.from(cards.freeze(cardId, reasonCode));
    }

    @PostMapping("/{cardId}/unfreeze")
    public ExperimentalCardResponse unfreeze(@PathVariable UUID cardId, @RequestParam String reasonCode) {
        return ExperimentalCardResponse.from(cards.unfreeze(cardId, reasonCode));
    }

    @PostMapping("/{cardId}/cancel")
    public ExperimentalCardResponse cancel(@PathVariable UUID cardId, @RequestParam String reasonCode) {
        return ExperimentalCardResponse.from(cards.cancel(cardId, reasonCode));
    }
}
