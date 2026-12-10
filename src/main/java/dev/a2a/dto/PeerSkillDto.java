package dev.a2a.dto;

import java.util.List;

/**
 * Normalized skill entry extracted from a peer's A2A Agent Card.
 *
 * @param id          Skill identifier.
 * @param name        Human-readable skill name.
 * @param description Optional skill description.
 * @param tags        Optional list of skill tags.
 */
public record PeerSkillDto(String id, String name, String description, List<String> tags) {

    public PeerSkillDto {
        tags = tags == null ? List.of() : List.copyOf(tags);
    }
}
