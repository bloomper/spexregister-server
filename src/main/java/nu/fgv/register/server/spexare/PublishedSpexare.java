/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nu.fgv.register.server.spexare;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Published spexare by id and by name, as other applications' service accounts read them for credits: Spexipedia
 * ({@code SPEXIPEDIA}) for the credits of its numbers, Spexflix and Spexify ({@code MEDIA}) for those of videos and
 * tracks. Only the nickname and, when asked for, the name are answered; unpublished spexare never are.
 *
 * @author Anders Jacobsson
 * @since 2.0
 */
@Component
public class PublishedSpexare {

    public static final int MAX_IDS = 2_000;
    public static final int MAX_SEARCH = 50;

    private final JdbcClient jdbc;

    public PublishedSpexare(final JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static @Nullable String name(final @Nullable String first, final @Nullable String last) {
        final String name = ((first == null ? "" : first) + " " + (last == null ? "" : last)).strip();

        return name.isEmpty() ? null : name;
    }

    private static @Nullable String part(final @Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /**
     * The name of the spexare in the row ({@code first_name}, {@code last_name}), or none unless names were asked for.
     */
    public static Names names(final ResultSet rs, final boolean names) throws SQLException {
        if (!names) {
            return Names.NONE;
        }

        final String first = rs.getString("first_name");
        final String last = rs.getString("last_name");

        return new Names(name(first, last), part(first), part(last));
    }

    private static Spexare spexare(final ResultSet rs, final boolean names) throws SQLException {
        final Names given = names(rs, names);

        return new Spexare(UUID.fromString(rs.getString("uuid")), rs.getString("nick_name"), given.name(), given.firstName(), given.lastName());
    }

    /**
     * Published spexare among the ids (at most {@link #MAX_IDS} of them are looked at).
     */
    public List<Spexare> byIds(final Collection<UUID> ids, final boolean names) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT uuid, first_name, last_name, nick_name FROM spexare WHERE published = 1 AND uuid IN (:ids)")
                .param("ids", ids.stream().limit(MAX_IDS).map(UUID::toString).toList())
                .query((rs, _) -> spexare(rs, names))
                .list();
    }

    /**
     * Published spexare whose name or nickname contains every word of two letters or more (the first five), with their
     * names, by surname: at most {@code first} (25 when not given, never more than {@link #MAX_SEARCH}).
     */
    public List<Spexare> search(final String q, final @Nullable Integer first) {
        final List<String> words = List.of(q.toLowerCase(Locale.ROOT).strip().split("\\s+")).stream()
                .filter(word -> word.length() >= 2).limit(5).toList();

        if (words.isEmpty()) {
            return List.of();
        }

        final StringBuilder sql = new StringBuilder("SELECT uuid, first_name, last_name, nick_name FROM spexare WHERE published = 1");
        final Map<String, Object> params = new LinkedHashMap<>();

        for (int i = 0; i < words.size(); i++) {
            sql.append(" AND LOWER(CONCAT_WS(' ', first_name, last_name, nick_name)) LIKE :w").append(i);
            params.put("w" + i, "%" + words.get(i).replace("%", "\\%").replace("_", "\\_") + "%");
        }
        sql.append(" ORDER BY last_name, first_name LIMIT ").append(Math.clamp(first == null ? 25 : first, 1, MAX_SEARCH));

        return jdbc.sql(sql.toString()).params(params)
                .query((rs, _) -> spexare(rs, true))
                .list();
    }

    /**
     * A spexare's name as one string and as given names and surname, all null unless names were asked for.
     */
    public record Names(@Nullable String name, @Nullable String firstName, @Nullable String lastName) {
        static final Names NONE = new Names(null, null, null);
    }

    public record Spexare(UUID id, @Nullable String nickname, @Nullable String name, @Nullable String firstName,
                          @Nullable String lastName) {
    }
}
