package dev.a2a.agent.web;

import dev.a2a.agent.peer.PeerAgentDtos.AskPeerRequest;
import dev.a2a.agent.peer.PeerAgentDtos.AskPeerResponse;
import dev.a2a.agent.peer.PeerAgentDtos.CreatePeerRequest;
import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentDtos.RefreshPeerRequest;
import dev.a2a.agent.peer.PeerAgentDtos.UpdatePeerRequest;
import dev.a2a.agent.peer.PeerAgentService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for managing registered external A2A peer agents and triggering card discovery.
 */
@RestController
@RequestMapping("/api/agent/peers")
public class AgentPeerController {

    private final PeerAgentService peerService;

    public AgentPeerController(PeerAgentService peerService) {
        this.peerService = peerService;
    }

    @GetMapping
    public List<PeerAgentView> listPeers() {
        return peerService.listAll();
    }

    @GetMapping("/{id}")
    public PeerAgentView getPeer(@PathVariable UUID id) {
        return peerService.getById(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PeerAgentView createPeer(@Valid @RequestBody CreatePeerRequest request) {
        return peerService.create(request);
    }

    @PutMapping("/{id}")
    public PeerAgentView updatePeer(@PathVariable UUID id, @Valid @RequestBody UpdatePeerRequest request) {
        return peerService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletePeer(@PathVariable UUID id, @RequestParam long version) {
        peerService.delete(id, version);
    }

    @PostMapping(path = "/{id}/refresh", consumes = MediaType.APPLICATION_JSON_VALUE)
    public PeerAgentView refreshPeer(@PathVariable UUID id, @RequestBody RefreshPeerRequest ignoredBody) {
        return peerService.refresh(id);
    }

    @PostMapping(path = "/{id}/ask", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AskPeerResponse askPeer(@PathVariable UUID id, @Valid @RequestBody AskPeerRequest request) {
        return peerService.askPeerDirect(id, request);
    }
}
