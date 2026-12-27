package io.onedev.server.rest.resource;

import java.util.List;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotAcceptableException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.apache.commons.codec.digest.DigestUtils;
import org.apache.shiro.authz.UnauthorizedException;
import io.onedev.server.persistence.dao.Restrictions;

import io.onedev.server.service.AgentService;
import io.onedev.server.service.AgentTokenService;
import io.onedev.server.service.AuditService;
import io.onedev.server.model.Agent;
import io.onedev.server.model.AgentToken;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.rest.annotation.Api;
import io.onedev.server.rest.resource.support.CreatedToken;
import io.onedev.server.rest.resource.support.RestConstants;
import io.onedev.server.security.SecurityUtils;

@Path("/agent-tokens")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Singleton
public class AgentTokenResource {

	private final AgentTokenService tokenService;
	
	private final AgentService agentService;
	
	private final AuditService auditService;
	
	@Inject
	public AgentTokenResource(AgentTokenService tokenService, AgentService agentService, AuditService auditService) {
		this.tokenService = tokenService;
		this.agentService = agentService;
		this.auditService = auditService;
	}

	@Api(order=100)
	@Path("/{tokenId}")
    @GET
    public AgentToken getToken(@PathParam("tokenId") Long tokenId) {
    	if (!SecurityUtils.isAdministrator()) 
			throw new UnauthorizedException();
    	return tokenService.load(tokenId);
    }

	@Api(order=100, description="Get agent using specified token")
	@Path("/{tokenId}/agent")
    @GET
    public Agent getAgent(@PathParam("tokenId") Long tokenId) {
    	if (!SecurityUtils.isAdministrator()) 
			throw new UnauthorizedException();
		AgentToken token = tokenService.load(tokenId);
    	return agentService.findByToken(token);
    }
	
	@Api(order=200)
	@GET
    public List<AgentToken> queryTokens(@QueryParam("value") String value, 
    		@QueryParam("offset") @Api(example="0") int offset, 
    		@QueryParam("count") @Api(example="100") int count) {
		if (!SecurityUtils.isAdministrator())
			throw new UnauthorizedException();
		
    	if (count > RestConstants.MAX_PAGE_SIZE)
    		throw new NotAcceptableException("Count should not be greater than " + RestConstants.MAX_PAGE_SIZE);

		EntityCriteria<AgentToken> criteria = EntityCriteria.of(AgentToken.class);
		
		if (value != null) 
			criteria.add(Restrictions.eq(AgentToken.PROP_VALUE_HASH, DigestUtils.sha256Hex(value)));
		
    	return tokenService.query(criteria, offset, count);
    }
	
	@Api(order=500, description="Create an agent token and return its ID and secret value. Save the value from this response because it cannot be retrieved later.")
	@POST
	public CreatedToken createToken() {
		if (!SecurityUtils.isAdministrator())
			throw new UnauthorizedException();
		var token = new AgentToken();
		var value = token.generate();
		tokenService.createOrUpdate(token);
		auditService.audit(null, "created agent token via RESTful API", null, null);
		return new CreatedToken(token.getId(), value);
	}

	@Api(order=600)
	@Path("/{tokenId}")
    @DELETE
    public Response deleteToken(@PathParam("tokenId") Long tokenId) {
    	if (!SecurityUtils.isAdministrator())
			throw new UnauthorizedException();
    	tokenService.delete(tokenService.load(tokenId));
		auditService.audit(null, "deleted agent token via RESTful API", null, null);
    	return Response.ok().build();
    }
	
}
