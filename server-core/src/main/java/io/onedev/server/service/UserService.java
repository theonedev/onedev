package io.onedev.server.service;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;

import io.onedev.server.ai.AiTask;
import io.onedev.server.annotation.NoDBAccess;
import io.onedev.server.model.User;
import io.onedev.server.model.support.TwoFactorAuthentication;
import io.onedev.server.util.facade.UserCache;
import io.onedev.server.util.facade.UserFacade;

public interface UserService extends EntityService<User> {
	
	void create(User user);
	
	/**
	 * Update specified user
	 * 
	 * @param user
	 * 			user to save
	 * @param oldName
	 * 			in case of rename, this parameter should hold the original name 
	 * 			when above user object is initially loaded to ensure database
	 * 			integrity. Use <tt>null</tt> if original name does not exist, 
	 * 			or the name is not changed
	 */
	void update(User user, @Nullable String oldName);
	
	boolean enrollTwoFactorAuthentication(User user, TwoFactorAuthentication factor);

	boolean consumeRecoveryCode(User user, String code);

	/** Lock and refresh the user within the caller's transaction. */
	void lockForUpdate(User user);

	record PasswordReset(String emailAddress, String code) {}

	/**
	 * Pass null for administrator-initiated password setup. Ineligible accounts
	 * raise an exception for administrators and return null for public requests.
	 * Both flows return null if no verified recipient is available.
	 */
	@Nullable
	PasswordReset issuePasswordReset(User user, @Nullable String loginNameOrEmail);

	boolean resetPassword(String code, String encryptedPassword);

	void replicate(User user);

	void delete(User user);

	void delete(Collection<User> users);

	void enable(User user);

	void enable(Collection<User> users);
	
	void disable(User user);
	
	void disable(Collection<User> users);

	void convertToServiceAccount(User user);
	
	void convertToServiceAccounts(Collection<User> users);

	/**
	 * Find root user in the system. 
	 * 
	 * @return
	 * 			root user of the system. Never be <tt>null</tt>
	 */
	User getRoot();

	/**
	 * Find system user in the system. 
	 * 
	 * @return
	 * 			system user. Never be <tt>null</tt>
	 */
	User getSystem();
	
	/**
	 * Find unknown user in the system. 
	 * 
	 * @return
	 * 			unknown user. Never be <tt>null</tt>
	 */
	User getUnknown();
	
	/**
	 * Find user of specified name.
	 * <p>
	 * @param userName
	 * 			name of the user
	 * @return
	 * 			matching user, or <tt>null</tt> if not found 
	 */
	@Nullable 
	User findByName(String userName);
	
	@Nullable
	UserFacade findFacadeById(Long userId);

	@Nullable
	UserFacade findFacadeByName(String userName);
	
	@Nullable
	User findByFullName(String fullName);
	
	@Nullable
	User findByPasswordResetCode(String passwordResetCode);
	
	@Nullable
	User findByVerifiedEmailAddress(String emailAddress);
	
	List<User> query(@Nullable String term, int firstResult, int maxResults);
	
	int count(String term);

	void execute(User ai, AiTask task);
	
	@NoDBAccess
	File getWorkspaceDataBaseDir(Long userId);

	@NoDBAccess
	File getWorkspaceDataDir(Long userId, String dataKey, boolean createIfNotExist);

	@NoDBAccess
	boolean downloadWorkspaceData(Long userId, String dataKey, String path,
								  Consumer<InputStream> dataStreamHandler);

	@NoDBAccess
	void uploadWorkspaceData(Long userId, String dataKey, String path,
							 Consumer<OutputStream> dataStreamHandler);

	@NoDBAccess
	void notifyWorkspaceDataUploaded(Long userId, String dataKey);

	@NoDBAccess
	File getUsersDir();

	@NoDBAccess
	File getUserDir(Long userId);

	UserCache cloneCache();


}
