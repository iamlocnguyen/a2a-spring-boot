package dev.a2a.controller;

import dev.a2a.dto.CreatePeerRequest;
import dev.a2a.dto.PeerAgentResponse;
import dev.a2a.dto.PeerAskRequest;
import dev.a2a.dto.PeerAskResponse;
import dev.a2a.dto.UpdatePeerRequest;
import dev.a2a.service.PeerAgentService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API for managing external A2A peer agents, discovering their Agent Cards, and invoking them directly.
 */
@RestController
@RequestMapping("/api/peers")
public class PeerAgentController {

    private final PeerAgentService peerAgentService;

    public PeerAgentController(PeerAgentService peerAgentService) {
        this.peerAgentService = peerAgentService;
    }

    /**
     * Lists all registered peer agents.
     */
    @GetMapping
    public List<PeerAgentResponse> listPeers() {
        return peerAgentService.listPeers();
    }

    /**
     * Registers a new peer agent.
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PeerAgentResponse createPeer(@Valid @RequestBody CreatePeerRequest request) {
        return peerAgentService.createPeer(request);
    }

    /**
     * Returns details for a single peer agent.
     */
    @GetMapping("/{id}")
    public PeerAgentResponse getPeer(@PathVariable UUID id) {
        return peerAgentService.getPeer(id);
    }

    /**
     * Partially updates a peer agent's name, URL, protocol, token, or enabled status.
     */
    @PatchMapping("/{id}")
    public PeerAgentResponse updatePeer(
            @PathVariable UUID id, @Valid @RequestBody UpdatePeerRequest request) {
        return peerAgentService.updatePeer(id, request);
    }

    /**
     * Deletes a registered peer agent.
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletePeer(@PathVariable UUID id) {
        peerAgentService.deletePeer(id);
    }

    /**
     * Fetches the peer's Agent Card ({@code /.well-known/agent-card.json}) and updates stored skills and RPC URL.
     */
    @PostMapping("/{id}/discover")
    public PeerAgentResponse discoverPeer(@PathVariable UUID id) {
        return peerAgentService.discoverPeer(id);
    }

    /**
     * Directly sends a message to an enabled peer agent via A2A JSON-RPC 2.0.
     */
    @PostMapping("/{id}/ask")
    public PeerAskResponse askPeer(
            @PathVariable UUID id, @Valid @RequestBody PeerAskRequest request) {
        return peerAgentService.askPeer(id, request.message(), request.contextId());
    }
}
