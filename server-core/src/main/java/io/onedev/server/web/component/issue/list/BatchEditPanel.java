package io.onedev.server.web.component.issue.list;

import static io.onedev.server.model.User.Type.SERVICE;
import static io.onedev.server.web.component.issue.list.BuiltInFieldsBean.NAME_CONFIDENTIAL;
import static io.onedev.server.web.component.issue.list.BuiltInFieldsBean.NAME_ITERATION;
import static io.onedev.server.web.component.issue.list.BuiltInFieldsBean.NAME_STATE;
import static io.onedev.server.web.component.issue.list.BuiltInFieldsBean.PROP_CONFIDENTIAL;
import static io.onedev.server.web.component.issue.list.BuiltInFieldsBean.PROP_ITERATIONS;
import static io.onedev.server.web.component.issue.list.BuiltInFieldsBean.PROP_STATE;
import static io.onedev.server.web.translation.Translation._T;

import java.io.Serializable;
import java.lang.reflect.InvocationTargetException;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.ValidationException;

import org.apache.wicket.AttributeModifier;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.form.AjaxFormComponentUpdatingBehavior;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.ajax.markup.html.form.AjaxButton;
import org.apache.wicket.behavior.Behavior;
import org.apache.wicket.feedback.FencedFeedbackPanel;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.CheckBox;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.list.ListItem;
import org.apache.wicket.markup.html.list.ListView;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.PropertyModel;
import org.jspecify.annotations.Nullable;

import com.google.common.collect.Lists;

import io.onedev.server.OneDev;
import io.onedev.server.buildspecmodel.inputspec.InputContext;
import io.onedev.server.buildspecmodel.inputspec.InputSpec;
import io.onedev.server.model.Issue;
import io.onedev.server.model.Iteration;
import io.onedev.server.model.Project;
import io.onedev.server.model.support.administration.GlobalIssueSetting;
import io.onedev.server.model.support.issue.field.FieldUtils;
import io.onedev.server.model.support.issue.field.spec.FieldSpec;
import io.onedev.server.search.entity.issue.IssueQuery;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.IssueChangeService;
import io.onedev.server.service.SettingService;
import io.onedev.server.web.ajaxlistener.DisableGlobalAjaxIndicatorListener;
import io.onedev.server.web.behavior.RunTaskBehavior;
import io.onedev.server.web.component.comment.CommentInput;
import io.onedev.server.web.editable.BeanContext;
import io.onedev.server.web.editable.BeanDescriptor;
import io.onedev.server.web.editable.BeanEditor;
import io.onedev.server.web.editable.PropertyDescriptor;

abstract class BatchEditPanel extends Panel implements InputContext {

	private Set<String> selectedFields = new HashSet<>();

	private BuiltInFieldsBean builtInFieldsBean;
	
	private Serializable customFieldsBean;
	
	private BeanEditor builtInFieldsEditor;
	
	private BeanEditor customFieldsEditor;
	
	private String comment;
	
	private boolean sendNotifications;
	
	public BatchEditPanel(String id) {
		super(id);
	}

	private Behavior newOnChangeBehavior(Form<?> form) {
		return new AjaxFormComponentUpdatingBehavior("change") {

			@Override
			protected void onUpdate(AjaxRequestTarget target) {
				for (List<PropertyDescriptor> values: builtInFieldsEditor.getDescriptor().getProperties().values()) {
					for (PropertyDescriptor value: values) 
						value.setPropertyExcluded(!selectedFields.contains(value.getDisplayName()));
				}
				for (List<PropertyDescriptor> values: customFieldsEditor.getDescriptor().getProperties().values()) { 
					for (PropertyDescriptor value: values)
						value.setPropertyExcluded(!selectedFields.contains(value.getDisplayName()));
				}
				target.add(form);
			}
			
		};		
	}
	
	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		Form<?> form = new Form<Void>("form");
		form.setOutputMarkupId(true);
		
		form.add(new Label("title", MessageFormat.format(_T("Batch Editing {0} Issues"), getIssueCount())));
		
		form.add(new FencedFeedbackPanel("feedback", form));
		
		form.add(new CheckBox("stateCheck", new IModel<Boolean>() {

			@Override
			public void detach() {
			}

			@Override
			public Boolean getObject() {
				return selectedFields.contains(NAME_STATE);
			}

			@Override
			public void setObject(Boolean object) {
				if (object)
					selectedFields.add(NAME_STATE);
				else
					selectedFields.remove(NAME_STATE);
			}
			
		}).add(newOnChangeBehavior(form)));
		
		form.add(new CheckBox("confidentialCheck", new IModel<Boolean>() {

			@Override
			public void detach() {
			}

			@Override
			public Boolean getObject() {
				return selectedFields.contains(NAME_CONFIDENTIAL);
			}

			@Override
			public void setObject(Boolean object) {
				if (object)
					selectedFields.add(NAME_CONFIDENTIAL);
				else
					selectedFields.remove(NAME_CONFIDENTIAL);
			}
			
		}).add(newOnChangeBehavior(form)));
		
		form.add(new CheckBox("iterationCheck", new IModel<Boolean>() {

			@Override
			public void detach() {
			}

			@Override
			public Boolean getObject() {
				return selectedFields.contains(NAME_ITERATION);
			}

			@Override
			public void setObject(Boolean object) {
				if (object)
					selectedFields.add(NAME_ITERATION);
				else
					selectedFields.remove(NAME_ITERATION);
			}
			
		}).add(newOnChangeBehavior(form)));
		
		List<String> customFieldNames = new ArrayList<>();
		for (FieldSpec field: getIssueSetting().getFieldSpecs()) {
			if (SecurityUtils.canEditIssueField(getProject(), field.getName()))
				customFieldNames.add(field.getName());
		}
		
		form.add(new ListView<String>("customFields", customFieldNames) {

			@Override
			protected void populateItem(ListItem<String> item) {
				item.add(new CheckBox("customFieldCheck", new IModel<Boolean>() {

					@Override
					public void detach() {
					}

					@Override
					public Boolean getObject() {
						return selectedFields.contains(item.getModelObject());
					}

					@Override
					public void setObject(Boolean object) {
						if (object)
							selectedFields.add(item.getModelObject());
						else
							selectedFields.remove(item.getModelObject());
					}
					
				}).add(newOnChangeBehavior(form)));
				item.add(new Label("name", item.getModelObject()));
			}
			
		});
		
		builtInFieldsBean = new BuiltInFieldsBean();
		Class<? extends Serializable> fieldBeanClass = FieldUtils.getFieldBeanClass(false);
		Issue issue = new Issue();
		issue.setProject(getProject());
		if (getIssueQuery() != null && getIssueQuery().getCriteria() != null) {
			getIssueQuery().getCriteria().fill(issue);
			builtInFieldsBean.setIterations(issue.getIterations().stream()
					.map(it->it.getName()).collect(Collectors.toList()));
			customFieldsBean = issue.getFieldBean(fieldBeanClass);
		} else {
			try {
				customFieldsBean = fieldBeanClass.getDeclaredConstructor().newInstance();
			} catch (InstantiationException | IllegalAccessException | IllegalArgumentException 
					| InvocationTargetException | NoSuchMethodException | SecurityException e) {
				throw new RuntimeException(e);
			}
			FieldUtils.clearFields(customFieldsBean);
		}
		
		Set<String> excludedProperties = new HashSet<>();
		if (!selectedFields.contains(NAME_STATE))
			excludedProperties.add(PROP_STATE);
		if (!selectedFields.contains(NAME_CONFIDENTIAL))
			excludedProperties.add(PROP_CONFIDENTIAL);
		if (!selectedFields.contains(NAME_ITERATION))
			excludedProperties.add(PROP_ITERATIONS);
		
		builtInFieldsEditor = BeanContext.edit("builtInFieldsEditor", builtInFieldsBean, excludedProperties, true); 
		form.add(builtInFieldsEditor);

		excludedProperties = new HashSet<>();
		for (List<PropertyDescriptor> values: new BeanDescriptor(customFieldsBean.getClass()).getProperties().values()) {
			for (PropertyDescriptor value: values) {
				if (!selectedFields.contains(value.getDisplayName()))
					excludedProperties.add(value.getPropertyName());
			}
		}
		
		customFieldsEditor = BeanContext.edit("customFieldsEditor", customFieldsBean, excludedProperties, true); 
		form.add(customFieldsEditor);				

		form.add(new CommentInput("comment", new PropertyModel<String>(this, "comment"), false) {

			@Override
			protected Project getProject() {
				return BatchEditPanel.this.getProject();
			}

			@Override
			protected List<Behavior> getInputBehaviors() {
				return Lists.newArrayList(AttributeModifier.replace("placeholder", _T("Leave an optional note")));
			}
			
		});
		
		form.add(new CheckBox("sendNotifications", new PropertyModel<>(this, "sendNotifications"))
				.setVisible(SecurityUtils.getUser().getType() != SERVICE));
		
		form.add(new AjaxButton("save") {

			private RunTaskBehavior runTaskBehavior;
			
			@Override
			protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
				super.updateAjaxAttributes(attributes);
				attributes.getAjaxCallListeners().add(new DisableGlobalAjaxIndicatorListener());
			}

			@Override
			protected void onInitialize() {
				super.onInitialize();
				add(runTaskBehavior = new RunTaskBehavior() {
					
					@Override
					protected void runTask(AjaxRequestTarget target) {
						String state;
						if (selectedFields.contains(NAME_STATE))
							state = builtInFieldsBean.getState();
						else
							state = null;
						
						Boolean confidential;
						if (selectedFields.contains(NAME_CONFIDENTIAL))
							confidential = builtInFieldsBean.isConfidential();
						else
							confidential = null;
						
						Collection<Iteration> iterations;
						if (selectedFields.contains(NAME_ITERATION)) {
							iterations = new ArrayList<>();
							for (String each: builtInFieldsBean.getIterations()) {
								Iteration iteration = getProject().getHierarchyIteration(each);
								if (iteration != null)
									iterations.add(iteration);
							}
						} else {
							iterations = null;
						}
						
						Map<String, Object> fieldValues = FieldUtils.getFieldValues(getProject(), customFieldsBean, selectedFields);
						try {
							var user = SecurityUtils.getUser();
							var issues = new ArrayList<Issue>();
							getIssueIterator().forEachRemaining(issue -> {
								SecurityUtils.checkWorkOnProject(issue.getProject());
								issues.add(issue);
							});
							OneDev.getInstance(IssueChangeService.class).batchUpdate(
									user, issues.iterator(), state, confidential, iterations,
									fieldValues, comment, sendNotifications);
						} catch (ValidationException e) {
							form.error(e.getMessage());
							target.add(form);
							return;
						}
						onUpdated(target);
					}
					
				});
			}

			@Override
			protected void onSubmit(AjaxRequestTarget target) {
				Form<?> form = getForm();
				super.onSubmit(target);
				
				if (!selectedFields.isEmpty()) {
					runTaskBehavior.requestRun(target);
				} else {
					form.error(_T("Please select fields to update"));
					target.add(form);
				}
			}

			@Override
			protected void onError(AjaxRequestTarget target) {
				Form<?> form = getForm();
				super.onError(target);
				target.add(form);
			}
			
		});
		
		form.add(new AjaxLink<Void>("close") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				onCancel(target);
			}
			
		});
		form.add(new AjaxLink<Void>("cancel") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				onCancel(target);
			}
			
		});
		
		add(form);		
	}
	
	private GlobalIssueSetting getIssueSetting() {
		return OneDev.getInstance(SettingService.class).getIssueSetting();
	}

	@Override
	public List<String> getInputNames() {
		return getIssueSetting().getFieldNames();
	}

	@Override
	public InputSpec getInputSpec(String inputName) {
		return getIssueSetting().getFieldSpec(inputName);
	}
	
	protected abstract Project getProject();
	
	@Nullable
	protected abstract IssueQuery getIssueQuery();
	
	protected abstract Iterator<? extends Issue> getIssueIterator(); 
	
	protected abstract int getIssueCount();
	
	protected abstract void onUpdated(AjaxRequestTarget target);
	
	protected abstract void onCancel(AjaxRequestTarget target);
	
}
