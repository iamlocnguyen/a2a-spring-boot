package dev.a2a.agent.web;

import dev.a2a.agent.a2a.A2aCardService;
import dev.a2a.agent.a2a.A2aCardService.AgentCard;
import dev.a2a.agent.store.MemoryService;
import dev.a2a.agent.store.MemoryService.MemoryView;
import dev.a2a.agent.tool.Channel;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.agent.tool.ToolRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints for inspecting registered tools, live Agent Card, and managing personal memories.
 */
@RestController
@RequestMapping("/api/agent")
public class AgentMetaController {

    public record CreateMemoryRequest(
            @Size(max = 64, message = "Category must not exceed 64 characters.")
            String category,
            @NotBlank(message = "Content is required.")
            @Size(max = 2000, message = "Content must not exceed 2000 characters.")
            String content
    ) {}

    private final ToolRegistry registry;
    private final A2aCardService cardService;
    private final MemoryService memoryService;

    public AgentMetaController(
            ToolRegistry registry,
            A2aCardService cardService,
            MemoryService memoryService
    ) {
        this.registry = registry;
        this.cardService = cardService;
        this.memoryService = memoryService;
    }

    @GetMapping("/tools")
    public List<ToolDefinition> listTools() {
        return registry.definitions(Channel.LOCAL_UI);
    }

    @GetMapping("/card")
    public AgentCard previewCard() {
        return cardService.buildCard();
    }

    @GetMapping("/memories")
    public List<MemoryView> listMemories() {
        return memoryService.listRecent();
    }

    @PostMapping("/memories")
    @ResponseStatus(HttpStatus.CREATED)
    public MemoryView createMemory(@Valid @RequestBody CreateMemoryRequest request) {
        return memoryService.save(request.category(), request.content());
    }

    @DeleteMapping("/memories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMemory(@PathVariable UUID id) {
        memoryService.delete(id);
    }
}
