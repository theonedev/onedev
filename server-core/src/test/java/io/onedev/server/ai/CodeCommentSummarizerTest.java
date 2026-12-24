package io.onedev.server.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.hibernate.Session;
import org.hibernate.query.SelectionQuery;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.onedev.server.model.CodeComment;
import io.onedev.server.model.support.AiModelSetting;
import io.onedev.server.model.support.administration.AiSetting;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.service.SettingService;
import io.onedev.server.web.websocket.WebSocketService;

class CodeCommentSummarizerTest {

	private final CodeCommentSummarizer summarizer = new CodeCommentSummarizer();
	private final AiSetting ai = new AiSetting();
	private final ChatModel model = mock(ChatModel.class);
	private final TransactionService transactions = mock(TransactionService.class);
	private final ExecutorService executor = mock(ExecutorService.class);
	private final WebSocketService sockets = mock(WebSocketService.class);
	private final ObjectMapper mapper = new ObjectMapper();

	CodeCommentSummarizerTest() throws IllegalAccessException {
		var settings = mock(SettingService.class);
		when(settings.getAiSetting()).thenReturn(ai);
		var lite = mock(AiModelSetting.class);
		when(lite.getChatModel()).thenReturn(model);
		ai.setLiteModelSetting(lite);
		FieldUtils.writeField(summarizer, "settingService", settings, true);
		FieldUtils.writeField(summarizer, "transactionService", transactions, true);
		FieldUtils.writeField(summarizer, "executorService", executor, true);
		FieldUtils.writeField(summarizer, "webSocketService", sockets, true);
		FieldUtils.writeField(summarizer, "objectMapper", mapper, true);
	}

	private CodeComment comment(long id, String content) {
		var comment = new CodeComment();
		comment.setId(id);
		comment.setContent(content);
		return comment;
	}

	@Test
	void skipsCompletedCommentsAndDisabledModel() {
		var comment = comment(1, "Original");
		comment.setSummary("Title");
		summarizer.generateMissing(List.of(comment));
		ai.setLiteModelSetting(null);
		comment.setContent("Edited\ncontent");
		summarizer.generateMissing(List.of(comment));
		assertNull(comment.getSummary());
		assertEquals("Edited content", comment.getTitle());
		verifyNoInteractions(transactions, executor, model);
	}

	@Test
	void skipsOverlappingRequestsButAllowsEditsAndRetries() {
		var comment = comment(1, "Original");
		var page = List.of(comment);
		doAnswer(it -> {
			it.getArgument(0, Runnable.class).run();
			return null;
		}).when(transactions).runAfterCommit(any());
		doAnswer(it -> {
			it.getArgument(0, Runnable.class).run();
			return null;
		}).when(executor).execute(any());

		var invalid = ChatResponse.builder().aiMessage(AiMessage.from("[]")).build();
		when(model.chat(any(SystemMessage.class), any(UserMessage.class)))
				.thenAnswer(it -> {
					summarizer.generateMissing(page);
					comment.setContent("Edited");
					summarizer.generateMissing(page);
					return invalid;
				}).thenReturn(invalid);
		summarizer.generateMissing(page);
		verify(model, times(2)).chat(any(SystemMessage.class), any(UserMessage.class));
		assertNull(comment.getSummary());
		summarizer.generateMissing(page);
		verify(model, times(3)).chat(any(SystemMessage.class), any(UserMessage.class));
	}

	@Test
	@SuppressWarnings("unchecked")
	void batchesMissingTitlesAfterCommitAndDiscardsStaleOrInvalidResults() throws Exception {
		var first = comment(1, "First");
		var edited = comment(2, "Before edit");
		var blank = comment(3, "Third");
		var complete = comment(4, "Fourth");
		complete.setSummary("Existing");
		var last = comment(5, "Last");
		summarizer.generateMissing(List.of(first, edited, blank, complete, last));

		var callback = ArgumentCaptor.forClass(Runnable.class);
		verify(transactions).runAfterCommit(callback.capture());
		verifyNoInteractions(executor);
		callback.getValue().run();
		verify(executor).execute(callback.capture());
		verifyNoInteractions(model);

		var session = mock(Session.class);
		when(transactions.getSession()).thenReturn(session);
		SelectionQuery<CodeComment> query = mock(SelectionQuery.class, RETURNS_SELF);
		when(session.createSelectionQuery(anyString(), eq(CodeComment.class))).thenReturn(query);
		when(query.getResultList()).thenReturn(List.of(first, edited, blank, last));
		doAnswer(it -> {
			it.getArgument(0, Runnable.class).run();
			return null;
		}).when(transactions).run(any());
		edited.setContent("New content");
		var response = """
				{"5":"Last title","2":"Stale","1":"First\\ntitle","3":" ","999":"Unknown"}
				""";
		when(model.chat(any(SystemMessage.class), any(UserMessage.class)))
				.thenReturn(ChatResponse.builder().aiMessage(AiMessage.from(response)).build());
		callback.getValue().run();

		var message = ArgumentCaptor.forClass(UserMessage.class);
		verify(model).chat(any(SystemMessage.class), message.capture());
		assertEquals(Map.of("1", "First", "2", "Before edit", "3", "Third", "5", "Last"),
				mapper.readValue(message.getValue().singleText(), Map.class));
		assertEquals("First title", first.getTitle());
		assertEquals("Last title", last.getTitle());
		assertNull(edited.getSummary());
		assertNull(blank.getSummary());
		assertEquals("Existing", complete.getTitle());
		verify(sockets).notifyObservablesChange(List.of(CodeComment.getTitleChangeObservable(1L),
				CodeComment.getTitleChangeObservable(5L)), null);
	}
}
