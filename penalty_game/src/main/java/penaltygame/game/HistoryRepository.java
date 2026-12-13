package penaltygame.game;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class HistoryRepository {

	private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
	private final JdbcTemplate jdbcTemplate;
	private volatile boolean resultScoreColumnsChecked;

	public HistoryRepository(JdbcTemplate jdbcTemplate) { this.jdbcTemplate = jdbcTemplate; }

	public long startMatch(long roomId, int firstShooterSlot, long userSlot1, long userSlot2) {
		KeyHolder keyHolder = new GeneratedKeyHolder();
		jdbcTemplate.update(connection -> {
			PreparedStatement statement = connection.prepareStatement(
					"INSERT INTO matches (room_id, status, first_shooter_slot) VALUES (?, 'PLAYING', ?)", Statement.RETURN_GENERATED_KEYS);
			statement.setLong(1, roomId);
			statement.setInt(2, firstShooterSlot);
			return statement;
		}, keyHolder);
		long matchId = keyHolder.getKey().longValue();
		jdbcTemplate.update("INSERT INTO match_players (match_id, slot, user_id) VALUES (?, 1, ?)", matchId, userSlot1);
		jdbcTemplate.update("INSERT INTO match_players (match_id, slot, user_id) VALUES (?, 2, ?)", matchId, userSlot2);
		return matchId;
	}

	public void recordResult(long matchId, Integer winnerSlot, String endReason, int scoreSlot1, int scoreSlot2) {
		jdbcTemplate.update("INSERT INTO match_results (match_id, winner_slot, score_slot1, score_slot2, end_reason) "
				+ "VALUES (?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE winner_slot = VALUES(winner_slot), "
				+ "score_slot1 = VALUES(score_slot1), score_slot2 = VALUES(score_slot2), end_reason = VALUES(end_reason)",
				matchId, winnerSlot, scoreSlot1, scoreSlot2, endReason);
		jdbcTemplate.update("UPDATE matches SET status = 'FINISHED' WHERE match_id = ?", matchId);
	}

	public List<HistoryEntry> findHistory(long userId) {
		ensureResultScoreColumns();
		return jdbcTemplate.query("""
				SELECT mp.match_id, mp.slot, mr.winner_slot, mr.score_slot1, mr.score_slot2, mr.end_reason, mr.ended_at,
				       pp.display_name AS opponent_name
				FROM match_players mp
				JOIN match_results mr ON mr.match_id = mp.match_id
				JOIN match_players opponent ON opponent.match_id = mp.match_id AND opponent.slot <> mp.slot
				JOIN player_profiles pp ON pp.user_id = opponent.user_id
				WHERE mp.user_id = ? ORDER BY mr.ended_at DESC, mp.match_id DESC LIMIT 50
				""", (rs, row) -> entry(rs.getLong("match_id"), rs.getString("opponent_name"), rs.getInt("slot"),
					(Integer) rs.getObject("winner_slot"), rs.getString("end_reason"), rs.getInt("score_slot1"),
					rs.getInt("score_slot2"), rs.getTimestamp("ended_at")), userId);
	}

	/** Hỗ trợ database được tạo trước khi lịch sử đấu bắt đầu lưu tỉ số. */
	private synchronized void ensureResultScoreColumns() {
		if (resultScoreColumnsChecked) return;
		Set<String> existingColumns = new HashSet<>(jdbcTemplate.queryForList("""
				SELECT column_name FROM information_schema.columns
				WHERE table_schema = DATABASE() AND table_name = 'match_results'
				  AND column_name IN ('score_slot1', 'score_slot2')
				""", String.class));
		List<String> additions = new ArrayList<>();
		if (!existingColumns.contains("score_slot1")) additions.add("ADD COLUMN score_slot1 TINYINT UNSIGNED NOT NULL DEFAULT 0 AFTER winner_slot");
		if (!existingColumns.contains("score_slot2")) additions.add("ADD COLUMN score_slot2 TINYINT UNSIGNED NOT NULL DEFAULT 0 AFTER score_slot1");
		if (!additions.isEmpty()) jdbcTemplate.execute("ALTER TABLE match_results " + String.join(", ", additions));
		resultScoreColumnsChecked = true;
	}

	private HistoryEntry entry(long matchId, String opponentName, int ownSlot, Integer winnerSlot, String endReason,
			int scoreSlot1, int scoreSlot2, Timestamp endedAt) {
		String result = "CANCELLED".equals(endReason) || winnerSlot == null ? "DRAW" : winnerSlot == ownSlot ? "WIN" : "LOSS";
		String endedAtText = endedAt == null ? "" : DATE_FORMAT.format(endedAt.toLocalDateTime());
		return new HistoryEntry(matchId, opponentName, result, ownSlot == 1 ? scoreSlot1 : scoreSlot2,
				ownSlot == 1 ? scoreSlot2 : scoreSlot1, endedAtText);
	}

	public record HistoryEntry(long matchId, String opponentName, String result, int scoreYour, int scoreOpponent, String endedAt) {}
}
