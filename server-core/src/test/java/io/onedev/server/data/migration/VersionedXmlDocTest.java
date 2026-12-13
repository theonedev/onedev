package io.onedev.server.data.migration;

import com.thoughtworks.xstream.XStream;
import io.onedev.commons.loader.AppLoader;
import io.onedev.commons.loader.AppLoaderMocker;
import io.onedev.server.model.User;
import io.onedev.server.model.support.pullrequest.AutoMerge;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.model.support.pullrequest.PullRequestMergePlan;
import io.onedev.server.model.support.pullrequest.PullRequestMergePlan.Layer;
import io.onedev.server.persistence.dao.Dao;
import io.onedev.server.util.xstream.ReflectionConverter;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

public class VersionedXmlDocTest extends AppLoaderMocker {

	@Test
	public void restoresSavedAutoMergePathFromXml() {
		var xstream = new XStream();
		xstream.allowTypes(new Class<?>[]{AutoMerge.class, PullRequestMergePlan.class, Layer.class, MergeStrategy.class});
		xstream.registerConverter(new ReflectionConverter(xstream.getMapper(), xstream.getReflectionProvider()),
				XStream.PRIORITY_VERY_LOW);
		Mockito.when(AppLoader.getInstance(XStream.class)).thenReturn(xstream);

		var plan = new PullRequestMergePlan(List.of(
				new Layer(21L, "main", "a".repeat(40), MergeStrategy.CREATE_MERGE_COMMIT),
				new Layer(34L, "base", "b".repeat(40), MergeStrategy.SQUASH_SOURCE_BRANCH_COMMITS)));
		var user = new User();
		user.setId(1L);
		var dao = Mockito.mock(Dao.class);
		Mockito.when(AppLoader.getInstance(Dao.class)).thenReturn(dao);
		Mockito.when(dao.load(User.class, user.getId())).thenReturn(user);
		var settings = new AutoMerge();
		settings.enable(user, plan);

		var backup = VersionedXmlDoc.fromBean(settings);
		assertNotNull(backup.getRootElement().element("mergePlan").element("layers"));
		var restored = VersionedXmlDoc.fromXML(backup.toXML()).toBean(AutoMerge.class);
		assertEquals(user, restored.getUser());
		assertEquals(plan, restored.getMergePlan());
		assertEquals(plan.hashCode(), restored.getMergePlan().hashCode());
	}

	@Test
	public void test() {
		var xstream = new XStream();
		xstream.allowTypes(new Class<?>[]{Bean.class});
		Mockito.when(AppLoader.getInstance(XStream.class)).thenReturn(xstream);

		var bean = new Bean();
		bean.setName("\uD83E\uDD8A✅\uD83D\uDDC4️\uffffreplaceme");
		var xml = VersionedXmlDoc.fromBean(bean).toXML().replace("replaceme", "&#27;");
		Bean beanClone = (Bean) VersionedXmlDoc.fromXML(xml).toBean();
		assertEquals("\uD83E\uDD8A✅\uD83D\uDDC4️?", beanClone.getName());
	}

	@Override
	protected void setup() {
		
	}

	@Override
	protected void teardown() {

	}

	public static class Bean {
		
		private String name;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}
}
