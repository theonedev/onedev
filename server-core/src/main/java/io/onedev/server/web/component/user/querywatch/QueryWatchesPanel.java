package io.onedev.server.web.component.user.querywatch;

import static io.onedev.server.model.User.Type.ORDINARY;
import static io.onedev.server.web.translation.Translation._T;

import java.util.ArrayList;
import java.util.List;

import org.apache.wicket.Component;
import org.apache.wicket.ajax.AjaxRequestTarget;
import org.apache.wicket.markup.html.panel.GenericPanel;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.Model;

import io.onedev.server.model.User;
import io.onedev.server.web.component.tabbable.AjaxActionTab;
import io.onedev.server.web.component.tabbable.Tab;
import io.onedev.server.web.component.tabbable.Tabbable;

public abstract class QueryWatchesPanel extends GenericPanel<User> {
    
    public static final String TAB_ISSUE = "issue";

    public static final String TAB_PULL_REQUEST = "pull-request";

    public static final String TAB_BUILD = "build";
    
    public static final String TAB_PACK = "pack";

    public static final String TAB_COMMIT = "commit";

    private final String tabName;

    public QueryWatchesPanel(String id, IModel<User> model, String tabName) {
        super(id, model);
        this.tabName = tabName;
    }    
    
    @Override
    protected void onInitialize() {
        super.onInitialize();
        
        var ordinary = getModelObject().getType() == ORDINARY;
        List<Tab> tabs = new ArrayList<>();
        tabs.add(newTab(TAB_ISSUE, _T("Issue")));
        tabs.add(newTab(TAB_PULL_REQUEST, _T("Pull Request")));
        if (ordinary) {
            tabs.add(newTab(TAB_BUILD, _T("Build")));
            tabs.add(newTab(TAB_PACK, _T("Pack")));
            tabs.add(newTab(TAB_COMMIT, _T("Commit")));
        }

        if (tabName.equals(TAB_PULL_REQUEST)) {
            add(new PullRequestQueryWatchesPanel("content", getModel()));
        } else if (tabName.equals(TAB_ISSUE) || !ordinary) {
            add(new IssueQueryWatchesPanel("content", getModel()));
        } else if (tabName.equals(TAB_BUILD)) {
            add(new BuildQueryWatchesPanel("content", getModel()));
        } else if (tabName.equals(TAB_PACK)) {
            add(new PackQueryWatchesPanel("content", getModel()));
        } else if (tabName.equals(TAB_COMMIT)) {
            add(new CommitQueryWatchesPanel("content", getModel()));
        } else {
            throw new RuntimeException("Unexpected tab name: " + tabName);
        }
        add(new Tabbable("tabs", tabs));
    }

    private Tab newTab(String name, String title) {
        return new AjaxActionTab(Model.of(title)) {
            @Override
            protected void onSelect(AjaxRequestTarget target, Component tabLink) {
                onTabSelected(target, name);
            }
        }.setSelected(name.equals(tabName));
    }

    protected abstract void onTabSelected(AjaxRequestTarget target, String tabName);

}
