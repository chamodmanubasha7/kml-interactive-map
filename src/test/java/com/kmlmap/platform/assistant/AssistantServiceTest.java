package com.kmlmap.platform.assistant;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssistantServiceTest {

    private static final List<LandFacts.Fact> FACTS = List.of(new LandFacts.Fact("area", "The net area is 2 ha.", "file.kml", "CALCULATED"),
            new LandFacts.Fact("history", "Uploaded on 1 May.", "History", "ENTERED"));

    @Test
    void answersOnlyWithMatchingStoredFacts() {
        AssistantService.Answer a = AssistantService.stored("How big is it?", FACTS);
        assertFalse(a.generated());
        assertEquals(List.of("The net area is 2 ha."), a.sources().stream().map(AssistantService.Source::text).toList());
    }

    @Test
    void neverAnswersOwnershipOrValue() {
        AssistantService.Answer a = AssistantService.stored("Who owns this land and what is it worth?", FACTS);
        assertTrue(a.text().contains("does not know who owns"));
        assertTrue(a.sources().isEmpty());
    }

    @Test
    void saysWhenNothingFits() {
        assertTrue(AssistantService.stored("Is it steep?", FACTS).text().startsWith("Nothing is stored"));
        assertTrue(AssistantService.stored("asdf", FACTS).text().startsWith("No topic"));
    }
}
