package io.onedev.server.web.component.taskbutton;

import static io.onedev.server.web.translation.Translation._T;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.shiro.authz.UnauthorizedException;
import org.apache.wicket.Application;
import org.apache.wicket.Component;
import org.apache.wicket.ThreadContext;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.attributes.IAjaxCallListener;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.request.cycle.RequestCycle;
import org.jspecify.annotations.Nullable;

import io.onedev.commons.utils.ExceptionUtils;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.TaskLogger;
import io.onedev.commons.utils.WordUtils;
import io.onedev.server.logging.LogEntry;
import io.onedev.server.logging.StyleBuilder;
import io.onedev.server.web.component.modal.ModalPanel;
import io.onedev.server.web.component.taskbutton.TaskResult.PlainMessage;

public abstract class TaskButton extends AjaxButton {

	@Inject
	private TaskFutureService taskFutureService;

	@Inject
	private ExecutorService executorService;

	public TaskButton(String id) {
		super(id);
	}

	@Override
	protected void onError(AjaxRequestTarget target) {
				Form<?> form = getForm();
		target.add(form);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();
		setOutputMarkupPlaceholderTag(true);
	}
	
	protected String getTitle() {
		return _T(StringUtils.capitalize(WordUtils.uncamel(getId()).toLowerCase()));
	}
	
	@Override
	protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
		super.updateAjaxAttributes(attributes);
		attributes.getAjaxCallListeners().add(new IAjaxCallListener() {
			
			@Override
			public CharSequence getSuccessHandler(Component component) {
				return null;
			}
			
			@Override
			public CharSequence getPrecondition(Component component) {
				return String.format("onedev.server.taskButtonFormDirty = $('#%s').closest('form').hasClass('dirty');",
						getMarkupId());
			}
			
			@Override
			public CharSequence getInitHandler(Component component) {
				return null;
			}
			
			@Override
			public CharSequence getFailureHandler(Component component) {
				return null;
			}
			
			@Override
			public CharSequence getDoneHandler(Component component) {
				return null;
			}
			
			@Override
			public CharSequence getCompleteHandler(Component component) {
				return String.format(""
						+ "if (onedev.server.taskButtonFormDirty) "
						+ "  onedev.server.form.markDirty($('#%s').closest('form'));",
						getMarkupId());
			}
			
			@Override
			public CharSequence getBeforeSendHandler(Component component) {
				return null;
			}
			
			@Override
			public CharSequence getBeforeHandler(Component component) {
				return null;
			}
			
			@Override
			public CharSequence getAfterHandler(Component component) {
				return null;
			}
			
		});
	}

	protected void onCompleted(AjaxRequestTarget target, boolean successful) {
	}

	protected boolean isCancellable() {
		return true;
	}
		
	protected void submitTask(AjaxRequestTarget target) {
		boolean cancellable = isCancellable();
		String taskId = cancellable ? getSession().getId() + ":" + getPath() : UUID.randomUUID().toString();

		List<LogEntry> messages = new ArrayList<>();
		messages.add(new LogEntry(new Date(), _T("Please wait...")));
		var application = Application.get();
		var session = getSession();
		TaskFuture prevFuture = taskFutureService.getTaskFutures().put(taskId, new TaskFuture(executorService.submit(new Callable<TaskResult>() {

			@Override
			public TaskResult call() throws Exception {
				TaskLogger logger = new TaskLogger() {

					private final Map<String, StyleBuilder> styleBuilders = new ConcurrentHashMap<>();
					
					@Override
					public void log(String message, String sessionId) {
						synchronized (messages) {
							StyleBuilder styleBuilder;
							if (sessionId != null) {
								styleBuilder = styleBuilders.get(sessionId);
								if (styleBuilder == null) {
									styleBuilder = new StyleBuilder();
									styleBuilders.put(sessionId, styleBuilder);
								}
							} else {
								styleBuilder = new StyleBuilder();
							}
							messages.add(LogEntry.parse(message, styleBuilder));
						}
					}
					
				};		
				var oldContext = ThreadContext.detach();
				ThreadContext.setApplication(application);
				// Keep localization available without accessing a request recycled by Jetty.
				ThreadContext.setSession(session);
				try {
					return runTask(logger);
				} catch (Exception e) {	
					ExplicitException explicitException = ExceptionUtils.find(e, ExplicitException.class);
					if (explicitException != null) {
						logger.error(explicitException.getMessage());
					} else {
						UnauthorizedException unauthorizedException = ExceptionUtils.find(e, UnauthorizedException.class);
						if (unauthorizedException != null && unauthorizedException.getMessage() != null)
							logger.error(unauthorizedException.getMessage());
						else								
							logger.error(null, e);
					}
					return new TaskResult(false, new PlainMessage(_T("Error executing task")));
				} finally {
					ThreadContext.restore(oldContext);
				} 
			}
			
		}), messages, cancellable));
		
		if (prevFuture != null)
			prevFuture.cancel(true);
		
		new ModalPanel(target) {

			// Cleanup may remove the future before the user dismisses the dialog.
			private boolean successful;

			private @Nullable TaskResult readResultIfDone(TaskFuture future) {
				if (!future.isDone() || future.isCancelled())
					return null;
				try {
					var result = future.get();
					successful = result.isSuccessful();
					return result;
				} catch (InterruptedException | ExecutionException e) {
					throw new RuntimeException(e);
				}
			}

			@Override
			protected void onClosed() {
				super.onClosed();
				TaskFuture future = taskFutureService.getTaskFutures().remove(taskId);
				
				AjaxRequestTarget target = RequestCycle.get().find(AjaxRequestTarget.class).orElse(null);
				if (future != null) {
					readResultIfDone(future);
					future.cancel(true);
				}
				onCompleted(target, successful);
			}

			@Override
			protected Component newContent(String id) {
				return new TaskFeedbackPanel(id, getTitle(), cancellable) {

					@Override
					protected void onClose(AjaxRequestTarget target) {
						close();
					}

					@Override
					protected List<LogEntry> getLogEntries() {
						TaskFuture future = taskFutureService.getTaskFutures().get(taskId);
						if (future != null) 
							return future.getLogEntries();
						else
							return new ArrayList<>();
					}

					@Override
					protected TaskResult getResult() {
						TaskFuture future = taskFutureService.getTaskFutures().get(taskId);
						if (future == null)
							return new TaskResult(false, new PlainMessage(_T("Task result is no longer available")));
						return readResultIfDone(future);
					}

				};
			}
			
		};
	}
	
	@Override
	protected void onSubmit(AjaxRequestTarget target) {
				Form<?> form = getForm();
		super.onSubmit(target);
		target.focusComponent(null);
		target.add(form);
		submitTask(target);
	}
	
	protected abstract TaskResult runTask(TaskLogger logger) throws InterruptedException;
	
}
