<%
    if (htmlVersion) {
        print "<div style='margin-bottom:1em;'><b>${eventSummary}</b></div>"

        if (eventBody != null)
            print "<div style='margin-bottom:1em;'>${eventBody}</div>"

        print """
            <div>Click <a href='${eventUrl}'>this link</a> for details</div>
        """
	} else {
        print "${eventSummary}\n\n"

        if (eventBody != null)
            print "${eventBody}\n\n"

        print "Visit ${eventUrl} for details"
	}
%>
