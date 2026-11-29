package io.onedev.server.model.support.issue;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import io.onedev.server.OneDev;
import io.onedev.server.annotation.BranchName;
import io.onedev.server.annotation.Editable;
import io.onedev.server.service.SettingService;
import io.onedev.server.model.Issue;
import io.onedev.server.model.IssueSchedule;
import io.onedev.server.model.support.administration.GlobalIssueSetting;
import io.onedev.server.model.support.issue.transitionspec.TransitionSpec;
import io.onedev.server.search.entity.issue.IssueQueryUpdater;
import io.onedev.server.util.usage.Usage;
import io.onedev.server.web.component.issue.workflowreconcile.ReconcileUtils;
import io.onedev.server.web.component.issue.workflowreconcile.UndefinedFieldResolution;
import io.onedev.server.web.component.issue.workflowreconcile.UndefinedFieldValue;
import io.onedev.server.web.component.issue.workflowreconcile.UndefinedFieldValuesResolution;
import io.onedev.server.web.component.issue.workflowreconcile.UndefinedStateResolution;

@Editable
public class ProjectIssueSetting implements Serializable {
	
	@Serial
	private static final long serialVersionUID = 1L;
	
	private List<String> listFields;
	
	private List<String> listLinks;
	
	private List<BoardSpec> boardSpecs;

	private List<NamedIssueQuery> namedQueries;
	
	private List<TransitionSpec> transitionSpecs = new ArrayList<>();
	
	private Map<String, TimesheetSetting> timesheetSettings = new LinkedHashMap<>();

	private String branchPrefix;
	
	private transient GlobalIssueSetting setting;
	
	private GlobalIssueSetting getGlobalSetting() {
		if (setting == null)
			setting = OneDev.getInstance(SettingService.class).getIssueSetting();
		return setting;
	}

	@Nullable
	public List<String> getListFields() {
		return listFields;
	}
	
	public void setListFields(@Nullable List<String> listFields) {
		this.listFields = listFields;
	}

	@Nullable
	public List<String> getListLinks() {
		return listLinks;
	}

	public void setListLinks(List<String> listLinks) {
		this.listLinks = listLinks;
	}

	@Nullable
	public List<@Valid BoardSpec> getBoardSpecs() {
		return boardSpecs;
	}

	public void setBoardSpecs(@Nullable List<BoardSpec> boardSpecs) {
		this.boardSpecs = boardSpecs;
	}

	@Nullable
	public List<@Valid NamedIssueQuery> getNamedQueries() {
		return namedQueries;
	}

	public void setNamedQueries(@Nullable List<NamedIssueQuery> namedQueries) {
		this.namedQueries = namedQueries;
	}

	public Map<String, @Valid TimesheetSetting> getTimesheetSettings() {
		return timesheetSettings;
	}

	public void setTimesheetSettings(Map<String, TimesheetSetting> timesheetSettings) {
		this.timesheetSettings = timesheetSettings;
	}

	@NotNull
	public List<@Valid TransitionSpec> getTransitionSpecs() {
		return transitionSpecs;
	}

	public void setTransitionSpecs(List<TransitionSpec> transitionSpecs) {
		this.transitionSpecs = transitionSpecs;
	}

	@Editable(name="Branch Prefix", placeholder="Inherit from parent", rootPlaceholder="No prefix", description="""
			Optionally specify a prefix to be prepended (as a path segment) when generate issue branch. 
			For instance with prefix <code>feature</code>, generated issue branch will be 
			<code>feature/issue-100-some-title</code>""")
	@BranchName
	@Nullable
	public String getBranchPrefix() {
		return branchPrefix;
	}

	public void setBranchPrefix(@Nullable String branchPrefix) {
		this.branchPrefix = branchPrefix;
	}

	public void onRenameUser(String oldName, String newName) {
		if (boardSpecs != null) {
			for (BoardSpec board: boardSpecs)
				board.onRenameUser(getGlobalSetting(), oldName, newName);
		}
	}

	public Usage onDeleteUser(String userName) {
		Usage usage = new Usage();
		if (boardSpecs != null) {
			for (Iterator<BoardSpec> it = boardSpecs.iterator(); it.hasNext();) { 
				if (it.next().onDeleteUser(getGlobalSetting(), userName))
					it.remove();
			}
		}
		return usage.prefix("issue boards");
	}
	
	private Collection<IssueQueryUpdater> getNamedQueryUpdaters() {
		Collection<IssueQueryUpdater> updaters = new ArrayList<>();
		if (namedQueries != null) {
			for (NamedIssueQuery namedQuery: namedQueries) {
				updaters.add(new IssueQueryUpdater() {

					@Override
					protected Usage getUsage() {
						return new Usage().add("saved query '" + namedQuery.getName() + "'");
					}

					@Override
					protected boolean isAllowEmpty() {
						return true;
					}

					@Override
					protected String getIssueQuery() {
						return namedQuery.getQuery();
					}

					@Override
					protected void setIssueQuery(String issueQuery) {
						namedQuery.setQuery(issueQuery);
					}
					
				});
			}
		}
		return updaters;
	}

	public Collection<String> getUndefinedStates() {
		Set<String> undefinedStates = new HashSet<>();

		for (IssueQueryUpdater updater: getNamedQueryUpdaters())
			undefinedStates.addAll(updater.getUndefinedStates());

		if (boardSpecs != null) {
			for (BoardSpec board: boardSpecs)
				undefinedStates.addAll(board.getUndefinedStates());
		}
		
		for (TransitionSpec transition: transitionSpecs)
			undefinedStates.addAll(transition.getUndefinedStates());
		
		return undefinedStates;
	}

	public Collection<String> getUndefinedFields() {
		Set<String> undefinedFields = new HashSet<>();
		if (listFields != null) {
			for (String fieldName: listFields) {
				if (!fieldName.equals(Issue.NAME_STATE) 
						&& !fieldName.equals(IssueSchedule.NAME_ITERATION)
						&& getGlobalSetting().getFieldSpec(fieldName) == null) {
					undefinedFields.add(fieldName);
				}
			}
		}
		for (IssueQueryUpdater updater: getNamedQueryUpdaters())
			undefinedFields.addAll(updater.getUndefinedFields());
		if (boardSpecs != null) {
			for (BoardSpec board: boardSpecs) 
				undefinedFields.addAll(board.getUndefinedFields());
		}
		for (TransitionSpec transition: transitionSpecs)
			undefinedFields.addAll(transition.getUndefinedFields());
		return undefinedFields;
	}

	public Collection<UndefinedFieldValue> getUndefinedFieldValues() {
		Collection<UndefinedFieldValue> undefinedFieldValues = new HashSet<>();
		for (IssueQueryUpdater updater: getNamedQueryUpdaters())
			undefinedFieldValues.addAll(updater.getUndefinedFieldValues());
		if (boardSpecs != null) {
			for (BoardSpec board: boardSpecs)
				undefinedFieldValues.addAll(board.getUndefinedFieldValues());
		}
		for (TransitionSpec transition: transitionSpecs)
			undefinedFieldValues.addAll(transition.getUndefinedFieldValues());
		return undefinedFieldValues;
	}
	
	public void fixUndefinedStates(Map<String, UndefinedStateResolution> resolutions) {
		for (IssueQueryUpdater updater: getNamedQueryUpdaters())
			updater.fixUndefinedStates(resolutions);
		
		if (boardSpecs != null) {
			for (BoardSpec board: boardSpecs)
				board.fixUndefinedStates(resolutions);
		}
		
		for (Iterator<TransitionSpec> it = transitionSpecs.iterator(); it.hasNext();) {
			if (!it.next().fixUndefinedStates(resolutions))
				it.remove();
		}
	}
	
	public void fixUndefinedFields(Map<String, UndefinedFieldResolution> resolutions) {
		for (Map.Entry<String, UndefinedFieldResolution> entry: resolutions.entrySet()) {
			if (listFields != null) {
				if (entry.getValue().getFixType() == UndefinedFieldResolution.FixType.CHANGE_TO_ANOTHER_FIELD) 
					ReconcileUtils.renameItem(listFields, entry.getKey(), entry.getValue().getNewField());
				else 
					listFields.remove(entry.getKey());
			}
		}
		for (IssueQueryUpdater updater: getNamedQueryUpdaters())
			updater.fixUndefinedFields(resolutions);
		
		if (boardSpecs != null) 
			boardSpecs.removeIf(boardSpec -> !boardSpec.fixUndefinedFields(resolutions));		
		
		for (Iterator<TransitionSpec> it = transitionSpecs.iterator(); it.hasNext();) {
			if (!it.next().fixUndefinedFields(resolutions))
				it.remove();
		}
	}	
	
	public void fixUndefinedFieldValues(Map<String, UndefinedFieldValuesResolution> resolutions) {
		for (IssueQueryUpdater updater: getNamedQueryUpdaters())
			updater.fixUndefinedFieldValues(resolutions);
		
		if (boardSpecs != null) {
			for (Iterator<BoardSpec> it = boardSpecs.iterator(); it.hasNext();) {
				if (!it.next().fixUndefinedFieldValues(resolutions)) {
					it.remove();
					break;
				}
			}
		}
		
		for (Iterator<TransitionSpec> it = transitionSpecs.iterator(); it.hasNext();) {
			if (!it.next().fixUndefinedFieldValues(resolutions))
				it.remove();
		}
	}

}
