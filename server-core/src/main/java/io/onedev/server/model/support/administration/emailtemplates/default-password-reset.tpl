<%
	import org.unbescape.html.HtmlEscape

    if (htmlVersion) {
        print """
            Dear ${HtmlEscape.escapeHtml5(user.displayName)},
            <p style='margin: 16px 0;'>
            Use the link below to reset your password. It expires in one hour.
            <br><br>
			${passwordResetUrl}
        """
    } else {
        print "Dear ${user.displayName},\n\n"
        print "Use the link below to reset your password. It expires in one hour.\n\n"
        print "${passwordResetUrl}\n\n"
    }
%>
