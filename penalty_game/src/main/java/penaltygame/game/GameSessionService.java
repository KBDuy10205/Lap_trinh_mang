package penaltygame.game;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import penaltygame.room.RoomService;

/** Trạng thái realtime của một trận được giữ trong tiến trình; MySQL lưu lịch sử trận. */
@Service
public class GameSessionService {

	private static final long TURN_DURATION_MILLIS = 15_000L;
	private final Map<Long, MatchSession> matches = new ConcurrentHashMap<>();
	private final RoomService roomService;
	private final HistoryRepository historyRepository;

	public GameSessionService(RoomService roomService, HistoryRepository historyRepository) {
		this.roomService = roomService;
		this.historyRepository = historyRepository;
	}

	public synchronized Snapshot start(long userId) {
		RoomService.Snapshot room = roomService.current(userId);
		if (room == null || room.ownerId() != userId) throw new GameException("NOT_OWNER", "Chỉ chủ phòng được bắt đầu.");
		if (room.members().size() != 2) throw new GameException("PLAYERS_NOT_READY", "Cần đủ hai người chơi để bắt đầu.");
		MatchSession match = matches.get(room.roomId());
		if (match == null) {
			match = newMatch(room.roomId(), room.members().get(0).userId(), room.members().get(1).userId(), 1);
			matches.put(room.roomId(), match);
			roomService.markInProgress(room.roomId());
		}
		return snapshot(room.roomId(), match);
	}

	public synchronized Snapshot submit(long userId, Direction direction) {
		long roomId = requireRoomId(userId);
		MatchSession match = requireMatch(roomId);
		if (System.currentTimeMillis() > match.deadline) resolveTurn(match);
		if (match.slotOf(userId) == 0) throw new GameException("NOT_IN_MATCH", "Bạn không thuộc trận này.");
		acceptResult(match, match.engine.submitChoice(match.slotOf(userId), direction));
		return snapshot(roomId, match);
	}

	public synchronized Snapshot current(long userId) {
		long roomId = requireRoomId(userId);
		MatchSession match = matches.get(roomId);
		if (match == null) {
			roomService.markWaiting(roomId);
			throw new GameException("MATCH_UNAVAILABLE", "Trận cũ không còn sau khi server khởi động lại.");
		}
		if (!match.engine.isFinished() && System.currentTimeMillis() > match.deadline) resolveTurn(match);
		return snapshot(roomId, match);
	}

	public synchronized Snapshot agreeRematch(long userId) {
		long roomId = requireRoomId(userId);
		MatchSession match = requireMatch(roomId);
		if (!match.engine.isFinished()) throw new GameException("MATCH_NOT_FINISHED", "Chỉ có thể chơi lại sau khi trận kết thúc.");
		if (match.slotOf(userId) == 0) throw new GameException("NOT_IN_MATCH", "Bạn không thuộc trận này.");
		match.rematchVotes.add(userId);
		if (match.rematchVotes.size() == 2) {
			int firstShooter = match.engine.winnerSlot() == 1 ? 2 : 1;
			match = newMatch(roomId, match.userSlot1, match.userSlot2, firstShooter);
			matches.put(roomId, match);
		}
		return snapshot(roomId, match);
	}

	public synchronized Snapshot forfeit(long userId) {
		long roomId = requireRoomId(userId);
		MatchSession match = requireMatch(roomId);
		int slot = match.slotOf(userId);
		if (slot == 0) throw new GameException("NOT_IN_MATCH", "Bạn không thuộc trận này.");
		match.engine.forfeit(slot);
		recordFinished(match, match.engine.winnerSlot(), "FORFEIT");
		roomService.leaveAfterForfeit(userId);
		return snapshot(roomId, match);
	}

	public synchronized Snapshot leaveFinishedRoom(long userId) {
		long roomId = requireRoomId(userId);
		MatchSession match = requireMatch(roomId);
		if (!match.engine.isFinished()) throw new GameException("MATCH_NOT_FINISHED", "Chỉ có thể rời phòng tại đây sau khi trận kết thúc.");
		roomService.leaveAfterForfeit(userId);
		return snapshot(roomId, match);
	}

	public List<HistoryRepository.HistoryEntry> history(long userId) { return historyRepository.findHistory(userId); }

	private MatchSession newMatch(long roomId, long userSlot1, long userSlot2, int firstShooter) {
		return new MatchSession(userSlot1, userSlot2, new GameEngine(firstShooter), deadline(),
				historyRepository.startMatch(roomId, firstShooter, userSlot1, userSlot2));
	}

	private void resolveTurn(MatchSession match) { acceptResult(match, match.engine.resolveTimeout()); }

	private void acceptResult(MatchSession match, GameEngine.TurnResult result) {
		if (result == null) return;
		match.lastResult = result;
		if (result.finished()) recordFinished(match, match.engine.winnerSlot(), "NORMAL");
		else match.deadline = deadline();
	}

	private long requireRoomId(long userId) {
		RoomService.Snapshot room = roomService.current(userId);
		if (room == null) throw new GameException("NOT_IN_ROOM", "Bạn chưa ở trong phòng.");
		return room.roomId();
	}

	private MatchSession requireMatch(long roomId) {
		MatchSession match = matches.get(roomId);
		if (match == null) throw new GameException("NO_MATCH", "Phòng chưa bắt đầu trận.");
		return match;
	}

	private Snapshot snapshot(long roomId, MatchSession match) {
		GameEngine engine = match.engine;
		return new Snapshot(roomId, engine.turnNo(), engine.shooterSlot(), engine.keeperSlot(), engine.scoreSlot1(), engine.scoreSlot2(),
				match.deadline, engine.isFinished(), engine.winnerSlot(), match.rematchVotes.size(),
				match.lastResult == null ? null : match.lastResult.turnNo(), match.lastResult == null ? null : match.lastResult.outcome());
	}

	private void recordFinished(MatchSession match, Integer winnerSlot, String endReason) {
		if (match.historyRecorded) return;
		match.historyRecorded = true;
		historyRepository.recordResult(match.matchId, winnerSlot, endReason, match.engine.scoreSlot1(), match.engine.scoreSlot2());
	}

	private long deadline() { return System.currentTimeMillis() + TURN_DURATION_MILLIS; }

	private static class MatchSession {
		private final long userSlot1, userSlot2, matchId;
		private final GameEngine engine;
		private final Set<Long> rematchVotes = new HashSet<>();
		private GameEngine.TurnResult lastResult;
		private long deadline;
		private boolean historyRecorded;

		MatchSession(long userSlot1, long userSlot2, GameEngine engine, long deadline, long matchId) {
			this.userSlot1 = userSlot1;
			this.userSlot2 = userSlot2;
			this.engine = engine;
			this.deadline = deadline;
			this.matchId = matchId;
		}

		int slotOf(long userId) { return userId == userSlot1 ? 1 : userId == userSlot2 ? 2 : 0; }
	}

	public record Snapshot(long roomId, int turnNo, int shooterSlot, int keeperSlot, int scoreSlot1, int scoreSlot2,
			long deadline, boolean finished, Integer winnerSlot, int rematchVotes, Integer lastResolvedTurnNo, TurnOutcome lastOutcome) {}
	public static class GameException extends RuntimeException {
		public final String code;
		public GameException(String code, String message) { super(message); this.code = code; }
	}
}
