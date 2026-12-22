<%
    if (htmlVersion) {
        print "<div style='margin-bottom:1em;'><b>${eventSummary}</b></div>"

        if (eventBody != null)
            print "<div style='margin-bottom:1em;'>${eventBody}</div>"

        print """
            <div><a href='${eventUrl}'>View details</a></div>
        """
	} else {
        print "${eventSummary}\n\n"

        if (eventBody != null)
            print "${eventBody}\n\n"

        print "View details at ${eventUrl}"
	}
%>
