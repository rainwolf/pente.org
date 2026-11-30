<%@ page import="org.pente.game.*, org.pente.gameServer.tourney.*" %>

<% pageContext.setAttribute("title", "Tournaments"); %>

<%
   Resources resources = (Resources) application.getAttribute(
      Resources.class.getName());

   List signup = resources.getTourneyStorer().getUpcomingTournies();
   List<Tourney> currentT = resources.getTourneyStorer().getCurrentTournies();
   List<Tourney> completed = resources.getTourneyStorer().getCompletedTournies();
   TourneyStorer tourneyStorer = resources.getTourneyStorer();

   List<Tourney> completedDetails = new ArrayList();
   for (Tourney d : completed) {
      completedDetails.add(tourneyStorer.getTourney(d.getEventID()));
   }
   Collections.sort(completedDetails, (o1, o2) -> o2.getStartDate().compareTo(o1.getStartDate()));

%>
<%!
   private Tourney getLastTBTourney(List<Tourney> completedTournaments, int game) {
      for (Tourney t : completedTournaments) {
         if (t.getGame() == game) {
            return t;
         }
      }
      return null;
   }

   private Tourney getLastPenteOpenTBTourney(List<Tourney> completedTournaments) {
      for (Tourney t : completedTournaments) {
         if (t.getGame() == GridStateFactory.TB_PENTE) {
            List<Restriction> restrictions = t.getRestrictions();
            if (restrictions == null || restrictions.isEmpty()) {
               return t;
            }
         }
      }
      return null;
   }

   private Tourney getLastPenteUnder1800TBTourney(List<Tourney> completedTournaments) {
      for (Tourney t : completedTournaments) {
         if (t.getGame() == GridStateFactory.TB_PENTE) {
            List<Restriction> restrictions = t.getRestrictions();
            for (Restriction restriction : restrictions) {
               if (restriction.getType() == Restriction.RATING_RESTRICTION_BELOW) {
                  return t;
               }
            }
         }
      }
      return null;
   }

   private Tourney getLastPenteMastersTBTourney(List<Tourney> completedTournaments) {
      for (Tourney t : completedTournaments) {
         if (t.getGame() == GridStateFactory.TB_PENTE) {
            List<Restriction> restrictions = t.getRestrictions();
            for (Restriction restriction : restrictions) {
               if (restriction.getType() == Restriction.RATING_RESTRICTION_ABOVE) {
                  return t;
               }
            }
         }
      }
      return null;
   }
%>

<%
   Tourney tbGomoku = getLastTBTourney(completedDetails, GridStateFactory.TB_GOMOKU);
   Tourney tbKeryo = getLastTBTourney(completedDetails, GridStateFactory.TB_KERYO);
   Tourney tbBoat = getLastTBTourney(completedDetails, GridStateFactory.TB_BOAT_PENTE);
   Tourney tbDPente = getLastTBTourney(completedDetails, GridStateFactory.TB_DPENTE);
   Tourney tbConnect6 = getLastTBTourney(completedDetails, GridStateFactory.TB_CONNECT6);
   Tourney tbPoof = getLastTBTourney(completedDetails, GridStateFactory.TB_POOF_PENTE);
   Tourney tbDK = getLastTBTourney(completedDetails, GridStateFactory.TB_DKERYO);
   Tourney tbGPente = getLastTBTourney(completedDetails, GridStateFactory.TB_GPENTE);
   Tourney tbGo = getLastTBTourney(completedDetails, GridStateFactory.TB_GO);
   Tourney tbGo9x9 = getLastTBTourney(completedDetails, GridStateFactory.TB_GO9);
   Tourney tbGo13x13 = getLastTBTourney(completedDetails, GridStateFactory.TB_GO13);
   Tourney tbOPente = getLastTBTourney(completedDetails, GridStateFactory.TB_OPENTE);
   Tourney tbPenteOpen = getLastPenteOpenTBTourney(completedDetails);
   Tourney tbPenteBelow1800 = getLastPenteUnder1800TBTourney(completedDetails);
   Tourney tbPenteMasters = getLastPenteMastersTBTourney(completedDetails);
   Tourney tbSwap2Pente = getLastTBTourney(completedDetails, GridStateFactory.TB_SWAP2PENTE);
   Tourney tbSwap2Keryo = getLastTBTourney(completedDetails, GridStateFactory.TB_SWAP2KERYO);

   Tourney speedPente = getLastTBTourney(completedDetails, GridStateFactory.SPEED_PENTE);
%>

<%@ include file="../begin.jsp" %>
<%
   long signupCheckPid = 0;
   if (me != null) {
      DSGPlayerData signupCheckPlayer = dsgPlayerStorer.loadPlayer(me);
      if (signupCheckPlayer != null) {
         signupCheckPid = signupCheckPlayer.getPlayerID();
      }
   }
%>

<table border="0" cellpadding="0" cellspacing="0" width="100%">
   <tr>
      <td>
         <h3>Pente.org Tournament Area</h3>
         Use the links below to register for or view tournaments.<br>
         <br>

         <br>
      </td>
      <td valign="top">
         <%@ include file="/gameServer/rightAd.jsp" %>
      </td>
   </tr>
   <tr>
      <td colspan="2">
         <h3>Tournaments in Progress</h3>
      </td>
   </tr>
   <tr>
      <td colspan="2"><font face="Verdana, Arial, Helvetica, sans-serif" size="2">
            <% if (currentT.isEmpty()) { %>
         There are currently no tournaments in progress.
            <% }
         else {
             for (Tourney d: currentT) {
               Tourney t = tourneyStorer.getTourney(d.getEventID());
               boolean live = !t.isTurnBased();
               if (t.getNumRounds() > 0) { %>
            <% List<Long> rosterPids = tourneyStorer.getTourneyPlayerPids(d.getEventID());
               int numPlayers = rosterPids.size(); %>
         <b><%= SignupCheck.webMark(SignupCheck.isRegistered(rosterPids, signupCheckPid), true) %><a href="statusRound.jsp?eid=<%= t.getEventID() %>&round=<%= t.getNumRounds() %>">
            <%= t.getName() %>
         </a> (<%=(live ? "Live" : "Turn-Based")%> tournament</b>, round: <%=t.getNumRounds()%>, <%=numPlayers%>
         player<%=numPlayers==1?"":"s"%><b>)</b><br>
            <% } else { %>
            <% List<Long> rosterPids = tourneyStorer.getTourneyPlayerPids(d.getEventID());
               int numPlayers = rosterPids.size(); %>
         <b><%= SignupCheck.webMark(SignupCheck.isRegistered(rosterPids, signupCheckPid), false) %><a href="status.jsp?eid=<%= t.getEventID() %>">
            <%= t.getName() %>
         </a> (<%=(live ? "Live" : "Turn-Based")%> tournament, </b> <%=numPlayers%>
         player<%=numPlayers==1?"":"s"%><b>)</b><br>
            <% }
             }
         } %>
      </td>
   </tr>
   <tr>
      <td>&nbsp;</td>
   </tr>
   <tr>
      <td colspan="2">
         <h3>Upcoming Tournaments</h3>
      </td>
   </tr>
   <tr>
      <td colspan="2"><font face="Verdana, Arial, Helvetica, sans-serif" size="2">
            <% if (signup.isEmpty()) { %>
         There are currently no upcoming tournaments.
            <% }
         else {
             for (Iterator it = signup.iterator(); it.hasNext();) {
               Tourney d = (Tourney) it.next();
               Tourney t = tourneyStorer.getTourney(d.getEventID());
                boolean live = !t.isTurnBased();%>
            <% List<Long> rosterPids = tourneyStorer.getTourneyPlayerPids(d.getEventID());
               int numPlayers = rosterPids.size(); %>
         <b><%= SignupCheck.webMark(SignupCheck.isRegistered(rosterPids, signupCheckPid), false) %><a href="tournamentConfirm.jsp?eid=<%= t.getEventID() %>">
            <%= t.getName() %>
         </a> (<%=(live ? "Live" : "Turn-Based")%> tournament, </b> <%=numPlayers%>
         player<%=numPlayers==1?"":"s"%><b>)</b><br>
            <% }
         } %>
      </td>
   </tr>
   <tr>
      <td>&nbsp;</td>
   </tr>
   <tr>
      <td align="center"><h2><b>Current Tournament Champs!</b></h2></td>
   </tr>
   <tr>
      <td>&nbsp;</td>
   </tr>
   <%--    <tr>--%>
   <%--        <td align="center">--%>
   <%--            <table width="27%" border="1" cellpadding="2" cellspacing="0" bordercolor="black">--%>
   <%--                <tr bgcolor="<%= bgColor1 %>">--%>
   <%--                    <td align="center" width="33%"><font color="white">Speed Pente</font></td>--%>
   <%--                </tr>--%>
   <%--                </tr>--%>
   <%--                <tr>--%>
   <%--                    <td align="center"><a href="statusRound.jsp?eid=<%= speedPente.getEventID() %>&round=<%= speedPente.getNumRounds() %>"><%=speedPente.getName()%></a></td>--%>
   <%--                </tr>--%>
   <%--                <tr>--%>
   <%--                    <td align="center"><a href="../profile?viewName=<%=speedPente.getWinner()%>"><%=speedPente.getWinner()%></a> <img src="/gameServer/images/crown.gif"></td>--%>
   <%--                </tr>--%>
   <%--                <tr>--%>
   <%--                    <td align="center"><img src="/gameServer/avatar?name=<%=speedPente.getWinner()%>" style="width:125px;height:125px;"></td>--%>
   <%--                </tr>--%>
   <%--            </table>--%>
   <%--        </td>--%>
   <%--    </tr>--%>
   <tr>
      <td>&nbsp;</td>
   </tr>
   <tr>
      <td align="center">
         <table width="80%" border="1" cellpadding="2" cellspacing="0" bordercolor="black">
            <tr bgcolor="<%= bgColor1 %>">
               <td align="center" width="33%"><font color="white">TB Pente Open</font></td>
               <td align="center" width="33%"><font color="white">TB Pente (below 1800)</font></td>
               <td align="center" width="33%"><font color="white">TB Pente (1800 and over)</font></td>
            </tr>
   </tr>
   <tr>
      <td align="center"><a
         href="statusRound.jsp?eid=<%= tbPenteOpen.getEventID() %>&round=<%= tbPenteOpen.getNumRounds() %>"><%=tbPenteOpen.getName()%>
      </a></td>
      <td align="center"><a
         href="statusRound.jsp?eid=<%= tbPenteBelow1800.getEventID() %>&round=<%= tbPenteBelow1800.getNumRounds() %>"><%=tbPenteBelow1800.getName()%>
      </a></td>
      <td align="center"><a
         href="statusRound.jsp?eid=<%= tbPenteMasters.getEventID() %>&round=<%= tbPenteMasters.getNumRounds() %>"><%=tbPenteMasters.getName()%>
      </a></td>
   </tr>
   <tr>
      <td align="center"><a href="../profile?viewName=<%=tbPenteOpen.getWinner()%>"><%=tbPenteOpen.getWinner()%>
      </a> <img src="/gameServer/images/bcrown.gif"></td>
      <td align="center"><a
         href="../profile?viewName=<%=tbPenteBelow1800.getWinner()%>"><%=tbPenteBelow1800.getWinner()%>
      </a> <img src="/gameServer/images/bcrown.gif"></td>
      <td align="center"><a href="../profile?viewName=<%=tbPenteMasters.getWinner()%>"><%=tbPenteMasters.getWinner()%>
      </a> <img src="/gameServer/images/scrown.gif"></td>
   </tr>
   <tr>
      <td align="center"><img src="/gameServer/avatar?name=<%=tbPenteOpen.getWinner()%>"
                              style="width:125px;height:125px;"></td>
      <td align="center"><img src="/gameServer/avatar?name=<%=tbPenteBelow1800.getWinner()%>"
                              style="width:125px;height:125px;"></td>
      <td align="center"><img src="/gameServer/avatar?name=<%=tbPenteMasters.getWinner()%>"
                              style="width:125px;height:125px;"></td>
   </tr>
</table>
</td>
</tr>
<tr>
   <td align="center">
      &nbsp
   </td>
</tr>
<tr>
   <td align="center">
      <table width="80%" border="1" cellpadding="2" cellspacing="0" bordercolor="black">
         <tr bgcolor="<%= bgColor1 %>">
            <td align="center" width="25%"><font color="white">TB Gomoku</font></td>
            <td align="center" width="25%"><font color="white">TB Boat-Pente</font></td>
            <td align="center" width="25%"><font color="white">TB Connect6</font></td>
         </tr>
         <tr>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbGomoku.getEventID() %>&round=<%= tbGomoku.getNumRounds() %>"><%=tbGomoku.getName()%>
            </a></td>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbBoat.getEventID() %>&round=<%= tbBoat.getNumRounds() %>"><%=tbBoat.getName()%>
            </a></td>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbConnect6.getEventID() %>&round=<%= tbConnect6.getNumRounds() %>"><%=tbConnect6.getName()%>
            </a></td>
         </tr>
         <tr>
            <td align="center"><a href="../profile?viewName=<%=tbGomoku.getWinner()%>"><%=tbGomoku.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
            <td align="center"><a href="../profile?viewName=<%=tbBoat.getWinner()%>"><%=tbBoat.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
            <td align="center"><a href="../profile?viewName=<%=tbConnect6.getWinner()%>"><%=tbConnect6.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
         </tr>
         <tr>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbGomoku.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbBoat.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbConnect6.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
         </tr>
         <tr bgcolor="<%= bgColor1 %>">
            <td align="center" width="25%"><font color="white">TB D-Pente</font></td>
            <td align="center"><font color="white">TB Poof-Pente</font></td>
            <td align="center"><font color="white">TB Keryo-Pente</font></td>
         </tr>
         <tr>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbDPente.getEventID() %>&round=<%= tbDPente.getNumRounds() %>"><%=tbDPente.getName()%>
            </a></td>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbPoof.getEventID() %>&round=<%= tbPoof.getNumRounds() %>"><%=tbPoof.getName()%>
            </a></td>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbKeryo.getEventID() %>&round=<%= tbKeryo.getNumRounds() %>"><%=tbKeryo.getName()%>
            </a></td>
         </tr>
         <tr>
            <td align="center"><a href="../profile?viewName=<%=tbDPente.getWinner()%>"><%=tbDPente.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
            <td align="center"><a href="../profile?viewName=<%=tbPoof.getWinner()%>"><%=tbPoof.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
            <td align="center"><a href="../profile?viewName=<%=tbKeryo.getWinner()%>"><%=tbKeryo.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
         </tr>
         <tr>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbDPente.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbPoof.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbKeryo.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
         </tr>
         <tr bgcolor="<%= bgColor1 %>">
            <td align="center"><font color="white">TB DK-Pente</font></td>
            <td align="center"><font color="white">TB G-Pente</font></td>
            <td align="center"><font color="white">TB O-Pente</font></td>
         </tr>
         <tr>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbDK.getEventID() %>&round=<%= tbDK.getNumRounds() %>"><%=tbDK.getName()%>
            </a></td>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbGPente.getEventID() %>&round=<%= tbGPente.getNumRounds() %>"><%=tbGPente.getName()%>
            </a></td>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbOPente.getEventID() %>&round=<%= tbOPente.getNumRounds() %>"><%=tbOPente.getName()%>
            </a></td>
         </tr>
         <tr>
            <td align="center"><a href="../profile?viewName=<%=tbDK.getWinner()%>"><%=tbDK.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
            <td align="center"><a href="../profile?viewName=<%=tbGPente.getWinner()%>"><%=tbGPente.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
            <td align="center"><a href="../profile?viewName=<%=tbOPente.getWinner()%>"><%=tbOPente.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
         </tr>
         <tr>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbDK.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbGPente.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbOPente.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
         </tr>
      </table>
   </td>
</tr>
<tr>
   <td align="center">
      <table width="80%" border="1" cellpadding="2" cellspacing="0" bordercolor="black">
         <tr bgcolor="<%= bgColor1 %>">
            <td align="center" width="33%"><font color="white">TB Swap2-Pente</font></td>
            <td align="center" width="33%"><font color="white">TB Swap2-Keryo Pente</font></td>
         </tr>
         <tr>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbSwap2Pente.getEventID() %>&round=<%= tbSwap2Pente.getNumRounds() %>"><%=tbSwap2Pente.getName()%>
            </a></td>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbGo9x9.getEventID() %>&round=<%= tbSwap2Keryo.getNumRounds() %>"><%=tbSwap2Keryo.getName()%>
            </a></td>
         </tr>
         <tr>
            <td align="center"><a href="../profile?viewName=<%=tbSwap2Pente.getWinner()%>"><%=tbSwap2Pente.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
            <td align="center"><a href="../profile?viewName=<%=tbSwap2Keryo.getWinner()%>"><%=tbSwap2Keryo.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
         </tr>
         <tr>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbSwap2Pente.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbSwap2Keryo.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
         </tr>
      </table>
   </td>
</tr>
<tr>
   <td align="center">
      &nbsp
   </td>
</tr>
<tr>
   <td align="center">
      <table width="80%" border="1" cellpadding="2" cellspacing="0" bordercolor="black">
         <tr bgcolor="<%= bgColor1 %>">
            <td align="center" width="33%"><font color="white">TB Go</font></td>
            <td align="center" width="33%"><font color="white">TB Go (9x9)</font></td>
            <td align="center" width="33%"><font color="white">TB Go (13x13)</font></td>
         </tr>
         <tr>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbGo.getEventID() %>&round=<%= tbGo.getNumRounds() %>"><%=tbGo.getName()%>
            </a></td>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbGo9x9.getEventID() %>&round=<%= tbGo9x9.getNumRounds() %>"><%=tbGo9x9.getName()%>
            </a></td>
            <td align="center"><a
               href="statusRound.jsp?eid=<%= tbGo13x13.getEventID() %>&round=<%= tbGo13x13.getNumRounds() %>"><%=tbGo13x13.getName()%>
            </a></td>
         </tr>
         <tr>
            <td align="center"><a href="../profile?viewName=<%=tbGo.getWinner()%>"><%=tbGo.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
            <td align="center"><a href="../profile?viewName=<%=tbGo9x9.getWinner()%>"><%=tbGo9x9.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
            <td align="center"><a href="../profile?viewName=<%=tbGo13x13.getWinner()%>"><%=tbGo13x13.getWinner()%>
            </a> <img src="/gameServer/images/bcrown.gif"></td>
         </tr>
         <tr>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbGo.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbGo9x9.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
            <td align="center"><img src="/gameServer/avatar?name=<%=tbGo13x13.getWinner()%>"
                                    style="width:125px;height:125px;"></td>
         </tr>
      </table>
   </td>
</tr>
<tr>
   <td>
      &nbsp
   </td>
</tr>
<tr>
   <td>
      <table border="1" cellpadding="2" cellspacing="0" bordercolor="black">
         <tr bgcolor="<%= bgColor1 %>">
            <td align="center" width="20%"><font color="white">Pente</font></td>
            <td align="center" width="20%"><font color="white">D-Pente</font></td>
            <td align="center" width="20%"><font color="white">Pente</font></td>
            <td align="center" width="20%"><font color="white">Speed-Pente</font></td>
            <td align="center" width="20%"><font color="white">Connect6</font></td>
         </tr>
</tr>
<tr>
   <td align="center">Pente - 16th Anniversary World Champion Tournament 2015</td>
   <td align="center">D-Pente - Fall 2005</td>
   <td align="center">Pente - Winter 2007 Below 1700</td>
   <td align="center">Speed 3:Hat trick?</td>
   <td align="center">Summer 2007 C6 Open</td>
</tr>
<tr>
   <td align="center"><a href="../profile?viewName=spavacz">spavacz</a> <img src="/gameServer/images/crown.gif"></td>
   <td align="center"><a href="../profile?viewName=richardiii">richardiii</a> <img src="/gameServer/images/crown.gif">
   </td>
   <td align="center"><a href="../profile?viewName=spifster">spifster</a> <img src="/gameServer/images/scrown.gif"></td>
   <td align="center"><a href="../profile?viewName=karlw">karlw</a> <img src="/gameServer/images/crown.gif"></td>
   <td align="center"><a href="../profile?viewName=zhangying">zhangying</a> <img src="/gameServer/images/crown.gif">
   </td>
</tr>
<tr>
   <td align="center"><img src="/gameServer/avatar?name=spavacz" style="width:125px;height:125px;"></td>
   <td align="center"><img src="/gameServer/avatar?name=richardiii" style="width:125px;height:125px;"></td>
   <td align="center"><img src="/gameServer/avatar?name=spifster" style="width:125px;height:125px;"></td>
   <td align="center"><img src="/gameServer/avatar?name=karlw" style="width:125px;height:125px;"></td>
   <td align="center">&nbsp;</td>
</tr>
</table>
</td>
</tr>
<tr>
   <td>&nbsp;</td>
</tr>
<tr>
   <td colspan="2">
      <h3>Past Tournaments</h3>
   </td>
</tr>
<tr>
   <td colspan="2"><font face="Verdana, Arial, Helvetica, sans-serif" size="2">
         <% try
         { 
         int year = 0;
          for (Iterator it = completedDetails.iterator(); it.hasNext();) {
             Tourney t = (Tourney) it.next(); 
//             Tourney t = tourneyStorer.getTourney(d.getEventID());
             Calendar cal = Calendar.getInstance();
            cal.setTime(t.getStartDate());  
            int tourneyYear = cal.get(Calendar.YEAR);
            if (year != tourneyYear) {
            year = tourneyYear;
            %>
      <h2><%=year%>
      </h2>
         <%
            }
            DSGPlayerData d = dsgPlayerStorer.loadPlayer(t.getWinnerPid());
            %>
      <b><a href="statusRound.jsp?eid=<%= t.getEventID() %>&round=<%= t.getNumRounds() %>">
         <%= t.getName() %>
      </a></b> (winner:
      <%@ include file="../playerLink.jspf" %>)&nbsp;
      <br>
         <%  }
         } 
         catch (Throwable t) 
         { 
           t.printStackTrace(); 
         } %>

      <h2>Before 2005</h2>
      <%-- older manual tournaments --%>
      <b><a href="old/tournament5Results.jsp">Pente - Tournament 5</a></b><br>
      <b><a href="old/tournament4Results.jsp">Pente - Tournament 4</a></b><br>
      <b><a href="old/tournament3Results.jsp">Pente - Tournament 3</a></b><br>
      <b><a href="old/tournament2Results.jsp">Pente - Tournament 2</a></b><br>
      <b><a href="old/tournament1Results.jsp">Pente - Tournament 1</a></b>
   </td>
</tr>

</table>
<br>

<%@ include file="../end.jsp" %>
