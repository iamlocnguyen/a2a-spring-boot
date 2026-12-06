package dev.a2a.agent.peer;

import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentDtos.PeerSkillView;
import dev.a2a.agent.tool.PeerMatchContext;
import dev.a2a.common.TextNormalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Deterministic server-side matcher for selecting the most relevant registered A2A peers
 * from PostgreSQL using Vietnamese/English lexical scoring plus a bounded personal-memory prior.
 *
 * Local metadata (tags, category, name) always outranks untrusted remote card text,
 * and card tokens are capped to prevent keyword-stuffing attacks.
 */
@Component
public class PeerMatcher {

    static final double WEIGHT_TAG = 3.0;
    static final double WEIGHT_CATEGORY = 2.5;
    static final double WEIGHT_NAME = 2.0;
    static final double WEIGHT_SKILL = 1.5;
    static final double WEIGHT_DESCRIPTION = 1.0;

    static final double LEXICAL_RATIO = 0.85;
    static final double PRIOR_RATIO = 0.15;
    static final double MIN_SCORE = 0.12;

    static final int MAX_CARD_SKILLS = 20;
    static final int MAX_CARD_TOKENS = 60;
    static final int DEFAULT_LIMIT = 5;
    static final int MAX_LIMIT = 5;

    public record PeerMatch(
            PeerAgentView peer,
            double score,
            List<String> matchedFields
    ) {}

    public List<PeerMatch> rank(
            List<PeerAgentView> candidates,
            String rawQuery,
            PeerCategory categoryFilter,
            Integer rawLimit,
            PeerMatchContext context
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        int limit = clampLimit(rawLimit);
        Set<String> queryTokens = TextNormalizer.tokenize(rawQuery);
        boolean browseMode = queryTokens.isEmpty();
        PeerMatchContext ctx = context == null ? PeerMatchContext.EMPTY : context;

        Set<String> priorTokens = new LinkedHashSet<>();
        priorTokens.addAll(ctx.memoryTokens());
        priorTokens.addAll(ctx.userMessageTokens());

        List<PeerMatch> matches = new ArrayList<>();
        for (PeerAgentView peer : candidates) {
            PeerCategory peerCategory = PeerCategory.parseOrDefault(peer.category(), PeerCategory.GENERAL);
            if (categoryFilter != null && peerCategory != categoryFilter) {
                continue;
            }
            FieldIndex index = FieldIndex.of(peer, peerCategory);
            double prior = scorePrior(priorTokens, index);

            if (browseMode) {
                matches.add(new PeerMatch(peer, prior, List.of()));
            } else {
                LexicalResult lex = scoreLexical(queryTokens, index);
                double total = LEXICAL_RATIO * lex.score() + PRIOR_RATIO * prior;
                if (total >= MIN_SCORE) {
                    matches.add(new PeerMatch(peer, total, lex.matchedFields()));
                }
            }
        }

        matches.sort(Comparator
                .comparingDouble(PeerMatch::score).reversed()
                .thenComparing(m -> TextNormalizer.fold(m.peer().name()))
                .thenComparing(m -> m.peer().id()));

        return matches.size() <= limit ? List.copyOf(matches) : List.copyOf(matches.subList(0, limit));
    }

    static int clampLimit(Integer rawLimit) {
        if (rawLimit == null) {
            return DEFAULT_LIMIT;
        }
        if (rawLimit < 1) {
            return 1;
        }
        return Math.min(rawLimit, MAX_LIMIT);
    }

    private static LexicalResult scoreLexical(Set<String> queryTokens, FieldIndex index) {
        if (queryTokens.isEmpty()) {
            return new LexicalResult(0.0, List.of());
        }
        double weightedSum = 0.0;
        Set<String> fields = new LinkedHashSet<>();
        for (String token : queryTokens) {
            double best = 0.0;
            String bestField = null;
            if (index.tagTokens().contains(token)) {
                best = WEIGHT_TAG;
                bestField = "tags";
            } else if (index.categoryTokens().contains(token)) {
                best = WEIGHT_CATEGORY;
                bestField = "category";
            } else if (index.nameTokens().contains(token)) {
                best = WEIGHT_NAME;
                bestField = "name";
            } else if (index.skillTokens().contains(token)) {
                best = WEIGHT_SKILL;
                bestField = "skills";
            } else if (index.descriptionTokens().contains(token)) {
                best = WEIGHT_DESCRIPTION;
                bestField = "description";
            }
            if (best > 0.0) {
                weightedSum += best;
                fields.add(bestField);
            }
        }
        double maxPossible = queryTokens.size() * WEIGHT_TAG;
        double normalized = maxPossible == 0.0 ? 0.0 : Math.min(1.0, weightedSum / maxPossible);
        return new LexicalResult(normalized, List.copyOf(fields));
    }

    private static double scorePrior(Set<String> priorTokens, FieldIndex index) {
        if (priorTokens.isEmpty()) {
            return 0.0;
        }
        double weightedSum = 0.0;
        int matched = 0;
        for (String token : priorTokens) {
            double best = 0.0;
            if (index.tagTokens().contains(token)) {
                best = WEIGHT_TAG;
            } else if (index.categoryTokens().contains(token)) {
                best = WEIGHT_CATEGORY;
            } else if (index.nameTokens().contains(token)) {
                best = WEIGHT_NAME;
            } else if (index.skillTokens().contains(token)) {
                best = WEIGHT_SKILL;
            }
            if (best > 0.0) {
                weightedSum += best;
                matched++;
            }
        }
        if (matched == 0) {
            return 0.0;
        }
        // Normalize against a bounded denominator so rich personal memories don't dilute strong topic matches.
        double denom = Math.min(priorTokens.size(), 8) * WEIGHT_TAG;
        return Math.min(1.0, weightedSum / denom);
    }

    private record LexicalResult(double score, List<String> matchedFields) {}

    private record FieldIndex(
            Set<String> tagTokens,
            Set<String> categoryTokens,
            Set<String> nameTokens,
            Set<String> skillTokens,
            Set<String> descriptionTokens
    ) {
        static FieldIndex of(PeerAgentView peer, PeerCategory category) {
            Set<String> tagTokens = new LinkedHashSet<>();
            if (peer.tags() != null) {
                for (String tag : peer.tags()) {
                    tagTokens.addAll(TextNormalizer.tokenize(tag));
                }
            }
            Set<String> categoryTokens = TextNormalizer.tokenize(category.slug() + " " + category.name());
            Set<String> nameTokens = TextNormalizer.tokenize(peer.name());

            StringBuilder skillBuf = new StringBuilder();
            if (peer.skills() != null) {
                int count = 0;
                for (PeerSkillView skill : peer.skills()) {
                    if (count++ >= MAX_CARD_SKILLS) {
                        break;
                    }
                    if (skill.name() != null) {
                        skillBuf.append(' ').append(skill.name());
                    }
                    if (skill.tags() != null) {
                        for (String t : skill.tags()) {
                            skillBuf.append(' ').append(t);
                        }
                    }
                }
            }
            Set<String> skillTokens = TextNormalizer.tokenizeCapped(skillBuf.toString(), MAX_CARD_TOKENS);
            Set<String> descTokens = TextNormalizer.tokenizeCapped(peer.cardDescription(), MAX_CARD_TOKENS);
            return new FieldIndex(tagTokens, categoryTokens, nameTokens, skillTokens, descTokens);
        }
    }
}
