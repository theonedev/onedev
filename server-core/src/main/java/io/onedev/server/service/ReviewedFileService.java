package io.onedev.server.service;

import io.onedev.server.model.ReviewedFile;
import io.onedev.server.model.User;

import java.util.Map;

public interface ReviewedFileService extends EntityService<ReviewedFile> {
	
	Map<String, ReviewedFile> query(User user, String commitHash);

	void createOrUpdate(ReviewedFile reviewedFile);
	
}
