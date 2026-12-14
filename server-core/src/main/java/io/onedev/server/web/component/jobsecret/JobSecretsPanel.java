package io.onedev.server.web.component.jobsecret;

import static io.onedev.server.web.translation.Translation._T;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import jakarta.inject.Inject;

import org.apache.commons.lang3.SerializationUtils;
import org.apache.wicket.Component;
import org.apache.wicket.Session;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.ajax.attributes.AjaxRequestAttributes;
import org.apache.wicket.ajax.markup.html.AjaxLink;
import org.apache.wicket.extensions.markup.html.repeater.data.grid.ICellPopulator;
import org.apache.wicket.extensions.markup.html.repeater.data.table.AbstractColumn;
import org.apache.wicket.extensions.markup.html.repeater.data.table.DataTable;
import org.apache.wicket.extensions.markup.html.repeater.data.table.IColumn;
import org.apache.wicket.extensions.markup.html.repeater.util.SortableDataProvider;
import org.apache.wicket.markup.ComponentTag;
import org.apache.wicket.markup.html.WebMarkupContainer;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.markup.repeater.Item;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;
import org.jspecify.annotations.Nullable;

import io.onedev.server.buildspecmodel.inputspec.SecretInput;
import io.onedev.server.data.migration.VersionedXmlDoc;
import io.onedev.server.model.Project;
import io.onedev.server.model.support.build.JobSecret;
import io.onedev.server.service.AuditService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.SettingService;
import io.onedev.server.util.CollectionUtils;
import io.onedev.server.web.ajaxlistener.ConfirmClickListener;
import io.onedev.server.web.behavior.sortable.SortBehavior;
import io.onedev.server.web.behavior.sortable.SortPosition;
import io.onedev.server.web.component.beaneditmodal.BeanEditModalPanel;
import io.onedev.server.web.component.datatable.DefaultDataTable;
import io.onedev.server.web.component.svg.SpriteImage;

public class JobSecretsPanel extends Panel {

	@Inject
	private SettingService settingService;

	@Inject
	private ProjectService projectService;

	@Inject
	private AuditService auditService;

	private DataTable<JobSecret, Void> secretsTable;

	private boolean showArchived;

	private Component toggleArchiveButton;

	public JobSecretsPanel(String id, @Nullable IModel<Project> projectModel) {
		super(id, projectModel);
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		String note = String.format(_T("<svg class='icon mr-2'><use xlink:href='%s'/></svg> " +
				"Jobs search the current project, then its parents, then global job secrets. The first authorized " +
				"secret with the requested name is used. Build logs mask single-line secret values " +
				"of at least <b>%d</b> characters."),
				SpriteImage.getVersionedHref("bulb"), SecretInput.MASK.length());
		add(new Label("secretsNote", note).setEscapeModelStrings(false));

		add(new AjaxLink<Void>("addNew") {

			@Override
			public void onClick(AjaxRequestTarget target) {
				editSecret(target, -1);
			}

		});

		add(toggleArchiveButton = new AjaxLink<Void>("toggleArchived") {
			@Override
			protected void onInitialize() {
				super.onInitialize();
				add(new Label("label", new IModel<String>() {
					@Override
					public String getObject() {
						return showArchived? _T("Hide Archived"): _T("Show Archived");
					}
				}));
			}

			@Override
			public void onClick(AjaxRequestTarget target) {
				showArchived = !showArchived;
				target.add(this);
				target.add(secretsTable);
			}

			@Override
			protected void onConfigure() {
				super.onConfigure();
				setVisible(getSecrets().stream().anyMatch(JobSecret::isArchived));
			}

		}.setOutputMarkupPlaceholderTag(true));

		List<IColumn<JobSecret, Void>> columns = new ArrayList<>();

		columns.add(new AbstractColumn<>(Model.of("")) {

			@Override
			public void populateItem(Item<ICellPopulator<JobSecret>> cellItem, String componentId, IModel<JobSecret> rowModel) {
				cellItem.add(new SpriteImage(componentId, "grip") {

					@Override
					protected void onComponentTag(ComponentTag tag) {
						super.onComponentTag(tag);
						tag.setName("svg");
						tag.put("class", "icon drag-indicator");
					}

				});
			}

			@Override
			public String getCssClass() {
				return "minimum actions";
			}

		});

		columns.add(new AbstractColumn<>(Model.of(_T("Name"))) {

			@Override
			public void populateItem(Item<ICellPopulator<JobSecret>> cellItem, String componentId,
									 IModel<JobSecret> rowModel) {
				var secret = rowModel.getObject();
				var fragment = new Fragment(componentId, "nameFrag", JobSecretsPanel.this);
				fragment.add(new Label("name", rowModel.getObject().getName()));
				fragment.add(new WebMarkupContainer("archived").setVisible(secret.isArchived()));
				cellItem.add(fragment);
			}

		});

		columns.add(new AbstractColumn<>(Model.of(_T("Authorization"))) {

			@Override
			public void populateItem(Item<ICellPopulator<JobSecret>> cellItem, String componentId,
									 IModel<JobSecret> rowModel) {
				if (rowModel.getObject().getAuthorization() != null)
					cellItem.add(new Label(componentId, rowModel.getObject().getAuthorization()));
				else
					cellItem.add(new Label(componentId, "<i>" + _T("Any job") + "</i>").setEscapeModelStrings(false));
			}

		});

		columns.add(new AbstractColumn<>(Model.of("")) {

			@Override
			public void populateItem(Item<ICellPopulator<JobSecret>> cellItem, String componentId,
									 IModel<JobSecret> rowModel) {
				Fragment fragment = new Fragment(componentId, "actionFrag", JobSecretsPanel.this);
				int index = getSecrets().indexOf(rowModel.getObject());

				fragment.add(new AjaxLink<Void>("edit") {

					@Override
					public void onClick(AjaxRequestTarget target) {
						editSecret(target, index);
					}

				});

				fragment.add(new AjaxLink<Void>("delete") {

					@Override
					protected void updateAjaxAttributes(AjaxRequestAttributes attributes) {
						super.updateAjaxAttributes(attributes);
						String message = MessageFormat.format(_T("Do you really want to delete job secret \"{0}\"?"), rowModel.getObject().getName());
						attributes.getAjaxCallListeners().add(new ConfirmClickListener(message));
					}

					@Override
					public void onClick(AjaxRequestTarget target) {
						var jobSecrets = new ArrayList<>(getSecrets());
						var jobSecret = jobSecrets.remove(index);
						saveSecrets(jobSecrets, "deleted job secret \"" + jobSecret.getName() + "\"", jobSecret, null);
						Session.get().success(MessageFormat.format(_T("Job secret \"{0}\" deleted"), rowModel.getObject().getName()));
						target.add(toggleArchiveButton);
						target.add(secretsTable);
					}

				});

				cellItem.add(fragment);
			}

			@Override
			public String getCssClass() {
				return "actions";
			}

		});

		SortableDataProvider<JobSecret, Void> dataProvider = new SortableDataProvider<>() {

			@Override
			public Iterator<? extends JobSecret> iterator(long first, long count) {
				return getDisplaySecrets(getSecrets()).stream().skip(first).limit(count).iterator();
			}

			@Override
			public long size() {
				return getDisplaySecrets(getSecrets()).size();
			}

			@Override
			public IModel<JobSecret> model(JobSecret object) {
				return Model.of(object);
			}
		};

		add(secretsTable = new DefaultDataTable<>("secrets", columns, dataProvider, Integer.MAX_VALUE, null));
		secretsTable.setOutputMarkupId(true);
		secretsTable.add(new SortBehavior() {

			@Override
			protected void onSort(AjaxRequestTarget target, SortPosition from, SortPosition to) {
				var secrets = getSecrets();
				var displayed = getDisplaySecrets(secrets);
				var reordered = new ArrayList<>(secrets);
				CollectionUtils.move(reordered, secrets.indexOf(displayed.get(from.getItemIndex())),
						secrets.indexOf(displayed.get(to.getItemIndex())));
				saveSecrets(reordered, "reordered job secrets", secrets, reordered);
				target.add(secretsTable);
			}

		}.sortable("tbody").handle(".drag-indicator"));

	}

	private List<JobSecret> getSecrets() {
		var project = (Project) getDefaultModelObject();
		return project != null ? project.getBuildSetting().getJobSecrets() : settingService.getJobSecrets();
	}

	private List<JobSecret> getDisplaySecrets(List<JobSecret> secrets) {
		return secrets.stream().filter(it -> showArchived || !it.isArchived()).toList();
	}

	private void editSecret(AjaxRequestTarget target, int index) {
		var secret = index == -1 ? new JobSecret() : SerializationUtils.clone(getSecrets().get(index));
		new BeanEditModalPanel<>(target, secret, _T("Edit Job Secret")) {

			@Override
			protected String onSave(AjaxRequestTarget target, JobSecret edited) {
				var secrets = new ArrayList<>(getSecrets());
				if (index == -1) {
					secrets.add(edited);
					saveSecrets(secrets, "created job secret \"" + edited.getName() + "\"", null, edited);
				} else {
					var oldSecret = secrets.set(index, edited);
					saveSecrets(secrets, "changed job secret \"" + edited.getName() + "\"", oldSecret, edited);
				}
				target.add(secretsTable, toggleArchiveButton);
				close();
				return null;
			}

		};
	}

	private void saveSecrets(List<JobSecret> secrets, String action, @Nullable Object oldValue, @Nullable Object newValue) {
		var project = (Project) getDefaultModelObject();
		if (project != null) {
			project.getBuildSetting().setJobSecrets(secrets);
			projectService.update(project);
			auditService.audit(project, action,
					oldValue != null ? VersionedXmlDoc.fromBean(oldValue).toXML() : null,
					newValue != null ? VersionedXmlDoc.fromBean(newValue).toXML() : null);
		} else {
			settingService.saveJobSecrets(secrets);
			auditService.audit(null, action, null, null);
		}
	}

}
