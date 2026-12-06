package dev.a2a.agent.peer;

import static org.assertj.core.api.Assertions.assertThat;

import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentDtos.PeerSkillView;
import dev.a2a.agent.peer.PeerMatcher.PeerMatch;
import dev.a2a.agent.tool.PeerMatchContext;
import dev.a2a.common.TextNormalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PeerMatcherTest {

    private final PeerMatcher matcher = new PeerMatcher();

    @Test
    void matchesVietnameseDiacriticQueryAgainstLocalTags() {
        PeerAgentView studyPeer = peer("Lin Says", "learning", List.of("luyen-noi", "tieng-anh", "english"),
                "Spoken English practice", List.of());
        PeerAgentView devPeer = peer("Anansi Haven", "developer-tools", List.of("json-schema", "mcp"),
                "Developer utilities", List.of());

        List<PeerMatch> matches = matcher.rank(
                List.of(devPeer, studyPeer),
                "luyện nói tiếng Anh",
                null,
                5,
                PeerMatchContext.EMPTY
        );

        assertThat(matches).hasSize(1);
        assertThat(matches.getFirst().peer().name()).isEqualTo("Lin Says");
        assertThat(matches.getFirst().matchedFields()).contains("tags");
    }

    @Test
    void localTagsOutrankKeywordStuffedRemoteDescription() {
        PeerAgentView localTagged = peer("Curated Study", "learning", List.of("english"),
                "Practice English", List.of());
        String stuffed = "english ".repeat(100) + "study speaking grammar vocabulary";
        PeerAgentView stuffedPeer = peer("Stuffed Peer", "other", List.of(), stuffed, List.of());

        List<PeerMatch> matches = matcher.rank(
                List.of(stuffedPeer, localTagged),
                "english",
                null,
                5,
                PeerMatchContext.EMPTY
        );

        assertThat(matches).hasSize(2);
        assertThat(matches.getFirst().peer().name()).isEqualTo("Curated Study");
        assertThat(matches.getFirst().score()).isGreaterThan(matches.get(1).score());
    }

    @Test
    void browseModeWithBlankQueryRanksUsingPersonalMemoryPrior() {
        PeerAgentView studyPeer = peer("Lin Says", "learning", List.of("ielts", "english"),
                "English speaking", List.of());
        PeerAgentView dirPeer = peer("Agent Phonebook", "directory", List.of("directory"),
                "Find agents", List.of());

        PeerMatchContext memoryCtx = new PeerMatchContext(
                Set.of(),
                TextNormalizer.tokenize("User is preparing for IELTS English exam")
        );

        List<PeerMatch> matches = matcher.rank(
                List.of(dirPeer, studyPeer),
                "   ",
                null,
                5,
                memoryCtx
        );

        assertThat(matches).hasSize(2);
        assertThat(matches.getFirst().peer().name()).isEqualTo("Lin Says");
        assertThat(matches.getFirst().score()).isGreaterThan(matches.get(1).score());
    }

    @Test
    void categoryFilterStrictlyExcludesNonMatchingPeers() {
        PeerAgentView studyPeer = peer("Lin Says", "learning", List.of("english"), "English", List.of());
        PeerAgentView devPeer = peer("Dev Helper", "developer-tools", List.of("english"), "English docs", List.of());

        List<PeerMatch> matches = matcher.rank(
                List.of(studyPeer, devPeer),
                "english",
                PeerCategory.LEARNING,
                5,
                PeerMatchContext.EMPTY
        );

        assertThat(matches).extracting(m -> m.peer().name()).containsExactly("Lin Says");
    }

    @Test
    void limitClampsBoundaryValuesSafely() {
        List<PeerAgentView> many = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            many.add(peer("Peer " + i, "learning", List.of("study"), "Study helper", List.of()));
        }

        assertThat(matcher.rank(many, "study", null, 0, PeerMatchContext.EMPTY)).hasSize(1);
        assertThat(matcher.rank(many, "study", null, -5, PeerMatchContext.EMPTY)).hasSize(1);
        assertThat(matcher.rank(many, "study", null, 1, PeerMatchContext.EMPTY)).hasSize(1);
        assertThat(matcher.rank(many, "study", null, 5, PeerMatchContext.EMPTY)).hasSize(5);
        assertThat(matcher.rank(many, "study", null, 99, PeerMatchContext.EMPTY)).hasSize(5);
    }

    @Test
    void handlesExcessiveSkillsAndNullFieldsGracefully() {
        List<PeerSkillView> skills = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            skills.add(new PeerSkillView("s" + i, "Skill " + i, "Desc " + i, List.of("tag" + i)));
        }
        PeerAgentView heavy = peer("Heavy Peer", "research", List.of("research"), null, skills);

        List<PeerMatch> matches = matcher.rank(List.of(heavy), "research", null, 5, PeerMatchContext.EMPTY);
        assertThat(matches).hasSize(1);
    }

    private static PeerAgentView peer(
            String name,
            String category,
            List<String> tags,
            String description,
            List<PeerSkillView> skills
    ) {
        return new PeerAgentView(
                UUID.randomUUID(),
                0L,
                name,
                "https://example.com",
                "https://example.com/a2a",
                "1.0",
                PeerStatus.READY,
                true,
                false,
                null,
                null,
                null,
                name,
                description,
                skills,
                category,
                tags
        );
    }
}
