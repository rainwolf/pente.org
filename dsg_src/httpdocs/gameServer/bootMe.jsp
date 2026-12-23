<%@ page import="org.pente.gameServer.server.*,
                 java.util.*,
                 java.security.MessageDigest,
                 org.apache.commons.codec.binary.Hex,
                 org.pente.gameServer.core.*" %>

<html>
<body>

<%
   String name = request.getParameter("name");
   String pidHash = request.getParameter("pidHash");

   ServletContext ctx = getServletContext();
   DSGPlayerStorer dsgPlayerStorer = (DSGPlayerStorer) ctx.getAttribute(DSGPlayerStorer.class.getName());
   DSGPlayerData dsgPlayerData = dsgPlayerStorer.loadPlayer(name);

   MessageDigest md = MessageDigest.getInstance("SHA-256");
   String text = "pente seeds-" + dsgPlayerData.getPlayerID();
   md.reset();
   md.update(text.getBytes("UTF-8"));
   String checkHash = new String(Hex.encodeHex(md.digest()));

   // players boot themselves, so the name has to be the one that is logged in
   boolean self = name.equals(request.getAttribute("name"));
   if (self && pidHash.equals(checkHash)) {
      Resources resources = (Resources) application.getAttribute(Resources.class.getName());
      List<Server> serverList = resources.getServers();
      for (Server s : serverList) {
         s.bootPlayer(name, 0);
      }
      response.sendRedirect("/gameServer/index.jsp");
   } else {
%>

<b>naughty, naughty, naughty... trying to boot someone else </b><br><br>

<%
   if (self && "lupulo".equals(name)) {
%>

<b>I expected: <%=checkHash%>
</b><br><br>
<b>I received: <%= org.pente.gameServer.client.web.HtmlEscape.html(pidHash) %>
</b><br><br>

<%

      }
   }

%>

</body>
</html>

