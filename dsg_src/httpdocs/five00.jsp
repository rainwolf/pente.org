<%@ page import="java.util.*, java.io.*" isErrorPage="true" %>

<html>
<head>
   <title>Pente.org Error</title>
</head>
<body>

<pre><font face="Courier" size="2" color="red">
   Stack trace:
   <% if (exception != null) {
      StringWriter trace = new StringWriter();
      exception.printStackTrace(new PrintWriter(trace));
      out.print(org.pente.gameServer.client.web.HtmlEscape.html(trace.toString()));
   }
      if (exception.getCause() != null) {
         out.write("<br><br>\n");
         StringWriter trace = new StringWriter();
         exception.getCause().printStackTrace(new PrintWriter(trace));
         out.print(org.pente.gameServer.client.web.HtmlEscape.html(trace.toString()));
      } %>
</font></pre>

</body>
</html>