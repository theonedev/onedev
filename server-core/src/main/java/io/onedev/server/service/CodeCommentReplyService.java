package io.onedev.server.service;

import java.util.Date;
import java.util.List;

import org.jspecify.annotations.Nullable;

import io.onedev.server.model.CodeCommentReply;
import io.onedev.server.model.User;

public interface CodeCommentReplyService extends EntityService<CodeCommentReply> {

	void create(CodeCommentReply reply);

	void update(CodeCommentReply reply);

	@Nullable
	CodeCommentReply findByMessageId(String messageId);
	
 	List<CodeCommentReply> query(User creator, Date fromDate, Date toDate);

}	
