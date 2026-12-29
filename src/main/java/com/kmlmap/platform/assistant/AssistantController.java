package com.kmlmap.platform.assistant;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Questions about a land. */
@RestController
@RequestMapping("/api")
public class AssistantController {

    private final AssistantService assistant;

    public AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    public record Question(String question, boolean ai) {
    }

    @GetMapping("/assistant")
    public AssistantService.Status status() {
        return assistant.status();
    }

    @PostMapping("/lands/{id}/questions")
    public AssistantService.Answer ask(@PathVariable long id, @RequestBody Question q) {
        return assistant.ask(id, q.question(), q.ai());
    }
}
