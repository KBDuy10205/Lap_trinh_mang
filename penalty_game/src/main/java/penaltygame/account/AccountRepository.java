package penaltygame.account;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {

	private static final String ACCOUNT_SELECT = "SELECT a.user_id, a.username, a.password_hash, a.status, p.display_name "
			+ "FROM accounts a JOIN player_profiles p ON p.user_id = a.user_id ";
	private static final RowMapper<Account> ACCOUNT_MAPPER = (rs, row) -> new Account(
			rs.getLong("user_id"), rs.getString("username"), rs.getString("password_hash"),
			rs.getString("status"), rs.getString("display_name"));

	private final JdbcTemplate jdbcTemplate;

	public AccountRepository(JdbcTemplate jdbcTemplate) { this.jdbcTemplate = jdbcTemplate; }

	public Account findByUsername(String username) { return find(ACCOUNT_SELECT + "WHERE a.username = ?", username); }
	public Account findByUserId(long userId) { return find(ACCOUNT_SELECT + "WHERE a.user_id = ?", userId); }

	public boolean existsByEmail(String email) {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM accounts WHERE email = ?", Integer.class, email) > 0;
	}

	public long createAccount(String username, String email, String passwordHash) {
		KeyHolder keyHolder = new GeneratedKeyHolder();
		jdbcTemplate.update(connection -> {
			PreparedStatement statement = connection.prepareStatement(
					"INSERT INTO accounts (username, email, password_hash) VALUES (?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
			statement.setString(1, username);
			statement.setString(2, email);
			statement.setString(3, passwordHash);
			return statement;
		}, keyHolder);
		if (keyHolder.getKey() == null) throw new IllegalStateException("Không lấy được mã tài khoản vừa tạo.");
		return keyHolder.getKey().longValue();
	}

	public void createProfile(long userId, String displayName) {
		jdbcTemplate.update("INSERT INTO player_profiles (user_id, display_name) VALUES (?, ?)", userId, displayName);
	}

	private Account find(String sql, Object value) {
		List<Account> accounts = jdbcTemplate.query(sql, ACCOUNT_MAPPER, value);
		return accounts.isEmpty() ? null : accounts.getFirst();
	}

	public record Account(long userId, String username, String passwordHash, String status, String displayName) {}
}
