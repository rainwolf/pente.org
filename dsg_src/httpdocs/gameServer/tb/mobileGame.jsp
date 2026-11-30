<%@ page import="org.pente.game.*,
                 org.pente.turnBased.*,
                 org.pente.turnBased.web.*,
                 org.pente.gameDatabase.*,
                 com.jivesoftware.base.*,
                 com.jivesoftware.base.filter.*,
                 java.text.*,
                 java.util.*" %>

<%@ page contentType="text/html; charset=UTF-8" %>
<%
   String loggedInStr = (String) request.getAttribute("name");
   if (loggedInStr == null) {
      response.sendRedirect("../index.jsp");
   } %>
<%
   com.jivesoftware.base.FilterChain filters =
      new com.jivesoftware.base.FilterChain(
         null, 1, new com.jivesoftware.base.Filter[]{
         new HTMLFilter(), new URLConverter(), new TBEmoticon(), new Newline()},
         new long[]{1, 1, 1, 1});

   TBGame game = (TBGame) request.getAttribute("game");
   TBSet set = game.getTbSet();

   DSGPlayerData p1 = (DSGPlayerData) request.getAttribute("p1");
   DSGPlayerGameData p1GameData = p1.getPlayerGameData(game.getGame());
   DSGPlayerData p2 = (DSGPlayerData) request.getAttribute("p2");
   DSGPlayerGameData p2GameData = p2.getPlayerGameData(game.getGame());
   String myTurn = (String) request.getAttribute("myTurn");
   if (myTurn == null) myTurn = "false";
   String setStatus = "active";
   if (set.isDraw()) {
      setStatus = "draw";
   } else if (set.isCancelled()) {
      setStatus = "cancelled";
   } else if (set.isCompleted()) {
      long wPid = set.getWinnerPid();
      if (wPid == p1.getPlayerID()) {
         setStatus = p1.getName() + " wins";
      } else if (wPid == p2.getPlayerID()) {
         setStatus = p2.getName() + " wins";
      }
   }
   String otherGame = "";
   if (set.isTwoGameSet()) {
      otherGame = Long.toString(set.getOtherGame(game.getGid()).getGid());
   }

   String moves = "";
   String messages = "";
   String moveNums = "";
   String seqNums = "";
   String dates = "";
   String players = ""; //indicates which seat made message
   String messageAuthors = "";
   for (int i = 0; i < game.getNumMoves(); i++) {
      moves += game.getMove(i) + ",";
   }
   if (moves.isEmpty()) {
      moves = ",";
   }
// if (loggedInStr.equals("rainwolf") || loggedInStr.equals(p1.getName()) || loggedInStr.equals(p2.getName())) {
   if ("rainwolf".equals(loggedInStr) || loggedInStr.equals(p1.getName()) || loggedInStr.equals(p2.getName()) || Boolean.TRUE.equals(request.getAttribute(org.pente.gameServer.kids.KidParentAccess.REQUEST_ATTR))) {
      final com.jivesoftware.base.FilterChain msgFilters = filters;
      for (TBMessageThread.Entry entry : TBMessageThread.entries(game,
            m -> m.getMessage().length() == 1 // bug in URLConverter
                  ? m.getMessage()
                  : MessageEncoder.encodeMessage(msgFilters.applyFilters(0, m.getMessage())),
            p1.getName(), p2.getName(), "<b>%s</b>: ", "<br>")) {
         messages += "\"" + entry.text + "\",";
         seqNums += entry.seqNbr + ",";
         moveNums += entry.moveNum + ",";
         dates += entry.date + ",";
         players += (entry.authorSeat == 2 ? "2" : "1") + ",";
         messageAuthors += "\"" + (entry.authorSeat == 1 ? p1.getName() : entry.authorSeat == 2 ? p2.getName() : "") + "\",";
      }
   }
   String tmpMsgs = "";
   if (!"".equals(messages)) {
//    tmpMsgs = messages.substring(0, messages.length() - 1);
      tmpMsgs = messages.substring(0, messages.length() - 1).replace("\\1", ",").replace("\\2", "'");
      messages = tmpMsgs;
   }
   if (!"".equals(moveNums)) {
      tmpMsgs = moveNums.substring(0, moveNums.length() - 1);
      moveNums = tmpMsgs;
   }
   if (!"".equals(messageAuthors)) {
      messageAuthors = messageAuthors.substring(0, messageAuthors.length() - 1);
   }


   Boolean showMessages = (Boolean) request.getAttribute("showMessages");
   if (showMessages == null) {
      showMessages = Boolean.valueOf(true);
   }

   String attach = (String) request.getAttribute("attach");
   if (attach == null) {
      attach = "true";
   }

   int height = 550;
   int width = 700;
   if (request.getParameter("h") != null) {
      try {
         height = Integer.parseInt(request.getParameter("h"));
      } catch (NumberFormatException n) {
      }
   }
   if (request.getParameter("w") != null) {
      try {
         width = Integer.parseInt(request.getParameter("w"));
      } catch (NumberFormatException n) {
      }
   }

   boolean isTombstone = game.getGame() == GridStateFactory.TB_TOMBSTONE;
   boolean isGo = game.getGame() == GridStateFactory.TB_GO || game.getGame() == GridStateFactory.TB_GO9 || game.getGame() == GridStateFactory.TB_GO13;
   boolean p1IsBlack = isGo || game.getGame() == GridStateFactory.TB_RENJU;
   int gridSize = 19;
   if (game.getGame() == GridStateFactory.TB_GO9) {
      gridSize = 9;
   } else if (game.getGame() == GridStateFactory.TB_GO13) {
      gridSize = 13;
   } else if (game.getGame() == GridStateFactory.TB_RENJU) {
      gridSize = 15;
   }

   // Renju opening state exposed to the client script (empty/blank for non-Renju)
   String renjuPhaseStr = "";
   String renjuOffersJs = "";
   if (game.getGame() == GridStateFactory.TB_RENJU) {
      String ph = game.getRenjuPhase();
      renjuPhaseStr = ph == null ? "" : ph;
      if (game.getRenjuOffers() != null) {
         StringBuilder sb = new StringBuilder();
         int[] ro = game.getRenjuOffers();
         for (int k = 0; k < ro.length; k++) {
            if (k > 0) sb.append(',');
            sb.append(ro[k]);
         }
         renjuOffersJs = sb.toString();
      }
   }

%>

<% pageContext.setAttribute("title", "Game"); %>
<% pageContext.setAttribute("leftNav", "false"); %>
<%@ include file="../begin.jsp" %>
<%
   boolean myTurnBool = !"false".equals(myTurn);
   DSGPlayerData meData = dsgPlayerStorer.loadPlayer(me);
   boolean amIaPlayer = game.getPlayer1Pid() == meData.getPlayerID() || game.getPlayer2Pid() == meData.getPlayerID();

   String cancelRequested = "false";
%>


<table border="0" colspacing="1" colpadding="1">

   <% String error = (String) request.getAttribute("error");
      if (error != null) { %>

   <tr>
      <td>
         <b><font face="Verdana, Arial, Helvetica, sans-serif" size="2" color="<%= textColor2 %>">
            Error: <%= error %>
         </font></b>
      </td>
   </tr>

   <%
      }
   %>

   <tr>
      <td>


         <!--

         <br>
         <br>
                 <ul>
                   <li>Tap anywhere on the board and the game will reset to its final state. If you tapped/clicked on an empty spot a stone was placed, otherwise not.
                   </li>
                   <li>The cells in the table of moves are clickable.
                   </li>
                   <li>Report any bugs <a href="http://www.pente.org/gameServer/forums/thread.jspa?forumID=5&threadID=230510&tstart=0">here</a>.
                   </li>
                   <li>For an optimal experience, start moving your finger as soon as you touch the board.
                   </li>
         </ul>
          <center> -->

         <script type='text/javascript'>
            var currentMove = -1;

            function selectMove(newMove) {
               // alert("cell " + newMove);
               let cell = document.getElementById('' + newMove);
               cell.style.background = '#AAF';
               resetAbstractBoard(abstractBoard);
               drawUntilMove = newMove + 1;
               if (game === 63 && drawUntilMove !== 1) {
                  drawUntilMove += 1;
               }
               replayGame(abstractBoard, moves, drawUntilMove);
               boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
               boardContext.fill();
               drawGrid(boardContext, boardColor, gridSize, true);
               drawGame();
               if (isTombstoneGame(game)) {
                  tombstoneDrawLastMarks(moves, drawUntilMove);
                  // navigating history cancels pending picks (back = undo)
                  tsOwn = -1;
                  tsDead = -1;
                  tombstoneUpdateButton();
               } else {
               lastMove = moves[drawUntilMove - 1];
               drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
               if (game === 63 && moves.length > 1) {
                  lastMove = moves[drawUntilMove - 2];
                  drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
               }
               }
               if (currentMove !== -1) {
                  let cell = document.getElementById('' + currentMove);
                  cell.style.background = '#FFF';
               }
               currentMove = newMove;
            }

            function changeCycle() {
               try {
                  fetch("/gameServer/tb/pref?name=tbCycle&value=" + document.getElementById('cycleCheck').checked, {credentials: "same-origin"}).catch(function () {});
               } catch (e) {}
               if (document.getElementById('cycleCheck').checked) {
                  cycleStr = "&cycle";
               } else {
                  cycleStr = "";
               }
            }

            function changeHidden() {
               if (document.getElementById('hideCheck').checked) {
                  hideStr = "&hide=yes";
               } else {
                  hideStr = "&hide=no";
               }
            }

            // function IsSelected()
            // {
            //    return currentRow==-1?false:true;
            // }

            // function GetSelectedRow()
            // {
            //    return currentRow;
            // }
         </script>


         <table class="tb-main">
            <tr>
               <td valign="top" width="70%">


                  <style>
.tb-actions { display:flex; flex-wrap:wrap; align-items:center; gap:6px; width:600px; margin-top:10px; }
.tb-actions > a.boldbuttons { float:none; margin:0; }
.tb-actions > a.boldbuttons.tb-end { margin-left:auto; }
.tb-actions > #drawOfferNote { order: 1; flex-basis: 100%; }
.tb-notes { box-sizing:border-box; width:250px; height:260px; margin:10px 0 0 auto; display:flex; flex-direction:column; gap:4px; }
.tb-notes textarea { flex:1 1 auto; min-height:0; box-sizing:border-box; width:100%; resize:none; padding:6px; font:13px/1.35 Verdana, Arial, Helvetica, sans-serif; border:1px solid #999; border-radius:3px; background:#fff; }
.tb-notes textarea[readonly] { background:#f2f2f2; color:#444; }
.tb-notes-server { max-height:60px; overflow:auto; white-space:pre-wrap; background:#eee; border:1px solid #ccc; padding:4px; font-size:12px; }
.tb-notes-sub { font-size:12px; }
.tb-notes-status { min-height:14px; font-size:11px; color:#666; }
/* narrow window: stack the side column (and the notes box) below the board */
@media (max-width: 960px) {
  table.tb-main > tbody > tr > td { display:block; width:auto; }
  .tb-notes { width:600px; max-width:100%; height:140px; margin-left:0; }
}
.tb-nav a.boldbuttons { float:none; display:inline-block; width:110px; text-align:center; }
                     /* Don't reserve vertical space for the score/message boxes
                        when they have no content (no Go score, no chat). */
                     #scoreBox:empty, #messageBox:empty { display: none; }
                  </style>
                  <div style="position: relative; top: 0; width: 600px; height: 600px; ">
                     <canvas id="stone" width="600" height="600"
                             style="position: absolute; left: 0; top: 0; z-index: -1;  "></canvas>
                     <canvas id="board" width="600" height="600"
                             style="position: absolute; left: 0; top: 0; z-index: 0;  "></canvas>
                     <canvas id="interactionLayer" width="600" height="600"
                             style="position: absolute; left: 0; top: 0; z-index: 1;  "></canvas>
                  </div>

                  <div id="scoreBox" style="width:550px; height:auto; margin-top:10px;"></div>
                  <div id="messageBox" style="width:550px; height:auto; background: #cf9; margin-top:10px;"></div>
                  <% if (!"false".equals(myTurn)) { %>
                  <div style="margin-top:10px;">Message: <input type="text" id="message" size="256" style="width:500px;"></div>
                  <br>
                  <br>
                  <label><input id="cycleCheck" name="cycleCheck" type="checkbox" onclick="changeCycle()"/> check
                     this to cycle to the next game after submitting</label>
                  <% } %>
                  <br>


                  <%
                     // Renju Taraguchi-10 opening decision pending? (gates Submit + opening buttons)
                     boolean renjuDecision = false;
                     if (game.getGame() == GridStateFactory.TB_RENJU && !"false".equals(myTurn)) {
                        String renjuPh = game.getRenjuPhase();
                        renjuDecision = TBGame.RENJU_SWAP.equals(renjuPh)
                                     || TBGame.RENJU_BRANCH.equals(renjuPh)
                                     || TBGame.RENJU_SELECTION.equals(renjuPh);
                     }
                     // Renju opening complete (never MOVE, an opening sub-phase) -> normal-play PASS + DRAW? buttons apply
                     boolean renjuComplete = game.getGame() == GridStateFactory.TB_RENJU
                                  && TBGame.RENJU_COMPLETE.equals(game.getRenjuPhase());
                  %>
                  <div class="tb-actions">
                     <% if ("false".equals(myTurn) && isGo) { %>
                     <a class="boldbuttons" href="javascript:drawTerritories();"><span>Draw territory</span></a>

                     <% }%>
                     <% if (!"false".equals(myTurn) && (game.getDPenteState() != 2)) { %>
                     <% if (!renjuDecision && !isTombstone) { %>
                     <a class="boldbuttons" href="javascript:submit();"><span>Submit</span></a>
                     <% } %>
                     <% if (isTombstone) { %><a class="boldbuttons" id="tombstoneBtn" href="javascript:tombstoneButton();"><span id="tombstoneBtnLabel">Place only a dead stone</span></a><% } %>
                     <% if (isGo) { %>
                     <a class="boldbuttons" href="javascript:submitPass();"><span>Pass</span></a>
                     <a class="boldbuttons" href="javascript:drawTerritories();"><span>Draw territory</span></a>
                     <%--</div>--%>
                     <%--<div class="buttonwrapper" style="margin-top:5px; width:580px;">--%>

                     <% } %>
                     <% if (renjuComplete) { %>
                     <a class="boldbuttons" href="javascript:submitPass();"><span>Pass</span></a>
                     <a class="boldbuttons" href="javascript:toggleDrawOffer();" id="drawOfferBtn"><span>Draw?</span></a>
                     <span id="drawOfferNote" style="display:none; font-weight:bold;">
                        Draw offer will be sent after you move</span>
                     <% if (game.isDrawOffered()) { %>
                     <b>Draw offered</b>
                     <a class="boldbuttons" href="javascript:acceptDraw();"><span>Accept draw</span></a>
                     <% } %>
                     <% } %>
                     <% } else if ((game.getPlayer1Pid() == meData.getPlayerID() || game.getPlayer2Pid() == meData.getPlayerID()) && game.isUndoRequested()) {
                     %>
                     <b>Undo requested</b>
                     <%
                     } else if ((game.getPlayer1Pid() == meData.getPlayerID() || game.getPlayer2Pid() == meData.getPlayerID()) && meData.hasPlayerDonated() && game.getState() == TBGame.STATE_ACTIVE && (game.getDPenteState() != 2)) {
                     %>
                     <a class="boldbuttons" href="javascript:requestUndo();"><span>Request undo</span></a>
                     <% } else if ((game.getPlayer1Pid() == meData.getPlayerID() || game.getPlayer2Pid() == meData.getPlayerID()) && game.isDrawOffered()) {
                     %>
                     <b>Draw offered — awaiting reply</b>
                     <%
                     }
                     %>
                     <% if (game.getDPenteState() == 2 && !"false".equals(myTurn)) { %>
                     <% if (game.getGame() == 77 || game.getGame() == 79) { %>
                     <a class="boldbuttons" href="javascript:swap2PlayAsP1();"><span>Play as P1 (white)</span></a>
                     <a class="boldbuttons" href="javascript:swap2PlayAsP2();"><span>Play as P2 (black)</span></a>
                     <% } else { %>
                     <a class="boldbuttons" href="javascript:dPentePlayAsP1();"><span>Play as P1 (white)</span></a>
                     <a class="boldbuttons" href="javascript:dPentePlayAsP2();"><span>Play as P2 (black)</span></a>
                     <% } %>
                     <% if ((game.getGame() == 77 || game.getGame() == 79) && game.getNumMoves() == 3) { %>
                     <a class="boldbuttons" href="javascript:swap2pass();"><span>Let P1 decide to swap</span></a>
                     <% } %>
                     <a class="boldbuttons tb-end" href="javascript:resign();"><span>Resign</span></a>
                     <a class="boldbuttons" href="javascript:requestCancel();"><span>Cancel Set</span></a>
                     <%
                     } else if (!"false".equals(myTurn)) { %>
                     <% if (game.getGame() == GridStateFactory.TB_RENJU) {
                        String renjuPh = game.getRenjuPhase();
                        if (TBGame.RENJU_SWAP.equals(renjuPh) && game.getNumMoves() == 4) { %>
                     <a class="boldbuttons" href="javascript:renjuSwapYes();"><span>Swap (take over)</span></a>
                     <span id="renjuOfferCount">0/10</span>
                     <a class="boldbuttons" href="javascript:renjuMoveBranch();"><span>Don't swap — place 1 or 10</span></a>
                     <% } else if (TBGame.RENJU_SWAP.equals(renjuPh)) { %>
                     <a class="boldbuttons" href="javascript:renjuSwapYes();"><span>Swap (take over)</span></a>
                     <a class="boldbuttons" href="javascript:renjuSwapNo();"><span>Don't swap</span></a>
                     <% } else if (TBGame.RENJU_BRANCH.equals(renjuPh)) { %>
                     <span id="renjuOfferCount">0/10</span>
                     <a class="boldbuttons" href="javascript:renjuMoveBranch();"><span>Place 1 or offer 10</span></a>
                     <% } else if (TBGame.RENJU_SELECTION.equals(renjuPh)) { %>
                     <a class="boldbuttons" href="javascript:renjuSelect();"><span>Place black's 5th + your 6th</span></a>
                     <% } } %>
                     <a class="boldbuttons tb-end" href="javascript:resign();"><span>Resign</span></a>
                     <a class="boldbuttons" href="javascript:requestCancel();"><span>Cancel Set</span></a>
                     <%
                        }
                     %>
                  </div>
                  <% if (!"false".equals(myTurn) && meData.hasPlayerDonated()) {
                     if (game.canHide(meData.getPlayerID()) || game.canUnHide(meData.getPlayerID())) { %>
                  <br>
                  <label><input id="hideCheck" name="hideCheck" type="checkbox"
                                onclick="changeHidden()" <%=(game.isHidden() ? "checked" : "")%>/> hide this game
                     from public view</label>
                  <%
                        }
                     }
                  %>
               </td>

               <td valign="top">

                  <table align="right" border=0 width="300px">
                     <tr>
                        <td>
                           <br>
                        </td>
                     </tr>
                     <tr>
                        <td>

                           <table align="right" border=1 width="250px">
                              <tr>
                                 <td></td>
                                 <td align="center" colspan="2">
                                    <font size="3">
                                       <b>
                                          <%= GridStateFactory.getGameName(game.getGame()) %>
                                       </b>
                                    </font>
                                 </td>
                              </tr>
                              <tr>
                                 <td width="10%"></td>
                                 <td width="45%" align="center" bgcolor="#<%=(!p1IsBlack?"FFFFFF":"000000")%>">
                                    <b><font color="<%=(!p1IsBlack?"black":"white")%>"><%=p1.getName()%>
                                    </font>
                                    </b>
                                 </td>
                                 <td align="center" bgcolor="#<%=(p1IsBlack?"FFFFFF":"000000")%>">
                                    <b><font color="<%=(p1IsBlack?"black":"white")%>"><%=p2.getName()%>
                                    </font>
                                    </b>
                                 </td>
                              </tr>

                           </table>
                        </td>
                     </tr>
                     <tr>
                        <td>
                           <div style="height:300px;position: relative; overflow:hidden;">
                              <div id="movesTable"
                                   style="height:300px; width: 270px; right: -20px; position: absolute; align: right; overflow:auto;">
                                 <table align="left" border=1 width="250px">

                                       <%
                                                    String coordinateLetters[] = {"A", "B", "C", "D", "E", "F", "G", "H", "J", "K", "L", "M", "N", "O", "P", "Q", "R", "S", "T"};
                                                    int row = 0;
                                       if (isTombstone) {
                                          for (TombstoneTurnRows.Row[] pr : TombstoneTurnRows.pairs(TombstoneTurnRows.rows(game))) {
                                       %>
                                    <tr>
<td width="10%" align="center"><%= ++row %></td>
<td onclick='selectMove(<%= pr[0].end %>)' id='<%= pr[0].end %>' width="45%" align="center"><%= pr[0].html %></td>
<% if (pr[1] != null) { %><td onclick='selectMove(<%= pr[1].end %>)' id='<%= pr[1].end %>' width="45%" align="center"><%= pr[1].html %></td><% } else { %><td></td><% } %>
</tr>
                                       <%
                                          }
                                       } else {
                                                    for (int i = 0; i < game.getNumMoves(); i++) {
                                                        if ((game.getGame() != 63) && (i % 2 == 0)) {
                                                %>
                                    <tr>
                                       <td width="10%" align="center"><%= ++row %>
                                       </td>
                                          <%
    }
    if ((game.getGame() == 63) && ((i % 4 == 3) || (i == 0))) {
    %>
                                    <tr>
                                       <td width="10%" align="center"><%= ++row %>
                                       </td>
                                       <%
                                          }
                                       %>
                                       <td onclick='selectMove(<%=i%>)' id='<%=i%>' width="45%"
                                           align="center">
                                          <%=" " + (game.getMove(i) > -1 && game.getMove(i) < gridSize * gridSize ? coordinateLetters[(game.getMove(i) % gridSize)] + (gridSize - (game.getMove(i) / gridSize)) : "PASS")%>
                                          <%
                                             //      if ((game.getGame() == 63) && (i != 0) && (i + 1 < game.getNumMoves())) {
                                             if ((game.getGame() == 63) && (i != 0)) {
                                                ++i;
                                          %>
                                          - <%="" + coordinateLetters[(game.getMove(i) % gridSize)] + (gridSize - (game.getMove(i) / gridSize))%>
                                          <%
                                             } %>
                                       </td>
                                       <%
                                          if (game.getNumMoves() == 1) {
                                       %>
                                       <td></td>
                                    </tr>
                                       <%
                                                    }
                                                    if ((game.getGame() != 63) && (i % 2 == 1)) {
                                                %>
                     </tr>
                        <%
                                                }
                                                if ((game.getGame() == 63) && (i % 4 == 2)) {
                                            %>
            </tr>
            <%
                  }
               }
               }
            %>
         </table>
      </td>
   </tr>
   <% if (game.getDPenteState() != 2) { %>
   <tr>
      <td>
         <table align="right" width="250px" class="tb-nav">
            <tr>
               <td width="50%" align="center">
                  <a class="boldbuttons" href="javascript:goBack();"><span>back</span></a>
               </td>
               <td align="center">
                  <a class="boldbuttons" href="javascript:goForward();"><span>forward</span></a>
               </td>
            </tr>
         </table>
      </td>
   </tr>

   <%
      }
   %>
   <tr>
      <td>
         <table align="right" border=1 width="250px">
            <tr>
               <td width="30%">Player 1
               </td>
               <td>
                  <% if (true) {
                     DSGPlayerData d = p1;
                     DSGPlayerGameData dsgPlayerGameData = p1GameData;
                  %>
                  <%@ include file="../playerLink.jspf" %>&nbsp;<% if (dsgPlayerGameData != null) { %>
                  <%@ include file="../ratings.jspf" %>
                  <% } %>
               </td>
            </tr>
            <tr>
               <td>Player 2
               </td>
               <td>
                  <%
                     d = p2;
                     dsgPlayerGameData = p2GameData;
                  %>
                  <%@ include file="../playerLink.jspf" %>&nbsp;<% if (dsgPlayerGameData != null) { %>
                  <%@ include file="../ratings.jspf" %>
                  <% }
                  }%>
               </td>
            </tr>
            <tr>
               <td>
                  Timer
               </td>
               <td>
                  <%= game.getDaysPerMove() %> days/move
               </td>
            </tr>
            <tr>
               <td>
                  Timeout
               </td>
               <td>
                  <%
                     DateFormat profileDateFormat = null;
                     TimeZone playerTimeZone = null;
                     TimeZone tz = TimeZone.getTimeZone(meData.getTimezone());
                     profileDateFormat = new SimpleDateFormat("MM/dd/yyyy HH:mm z");
                     profileDateFormat.setTimeZone(tz);
                  %>
                  <%= profileDateFormat.format(game.getTimeoutDate().getTime()) %>
               </td>
            </tr>
            <% if (!"".equals(otherGame)) {
            %>

            <tr>
               <td>
               </td>
               <td>
                  <script type="text/javascript" src="/gameServer/js/go.js"></script>
                  <a href="javascript:goWH('/gameServer/tb/game?gid=<%= otherGame %>&command=load&mobile');">other
                     game in the set</a>

               </td>
            </tr>

            <%}%>

         </table>


      </td>
   </tr>
   <% if (amIaPlayer) { %>
   <tr>
      <td>
         <div id="tbNotesBox" class="tb-notes" style="display:none;">
            <textarea id="tbNotesText" maxlength="2000" placeholder="Private notes for this game. Only you can see them." aria-label="Private notes"></textarea>
            <div id="tbNotesServer" class="tb-notes-server" style="display:none;"></div>
            <div id="tbNotesSub" class="tb-notes-sub" style="display:none;"><span id="tbNotesSubText"></span> <a id="tbNotesLink" href="/gameServer/subscriptions"></a></div>
            <div id="tbNotesStatus" class="tb-notes-status" aria-live="polite"></div>
         </div>
      </td>
   </tr>
   <% } %>
   <% if (!myTurnBool && amIaPlayer) { %>
   <tr>
      <td>
         <a class="boldbuttons" style="float: right" href="javascript:resign();"><span>Resign</span></a>
      </td>
   </tr>
   <% } %>
</table>

</td>
</tr>
</table>
<!-- </center> -->


<br>
<br>


<%--            <script type="text/javascript">--%>
<%--                window.google_analytics_uacct = "UA-20529582-2";--%>
<%--            </script>--%>


<%@ include file="../gameConstants.jspf" %>
<%@ include file="../boardScripts.jspf" %>

<% if (amIaPlayer) { %>
<script src="/gameServer/js/tbNotes.js?v=<%= new java.io.File(String.valueOf(application.getRealPath("/gameServer/js/tbNotes.js"))).lastModified() %>"></script>
<script>tbNotesInit(<%= game.getGid() %>);</script>
<% } %>

<script type="text/javascript">
   var moves = [<%=moves.substring(0, moves.length() - 1)%>];
   var messages = [<%=messages%>];
   var messageMoveNums = [<%=moveNums%>];
   var messageAuthors = [<%=messageAuthors%>];
   var active = <%=!"false".equals(myTurn)%>;
   var game = <%= game.getGame() %>;
   var isSwap2 = game === 77 || game === 79;
   var myName = "<%= me %>";
   var p1Name = "<%=p1.getName()%>";
   var p2Name = "<%=p2.getName()%>";
   var opponentName = "<%= (me.equals(p1.getName())?p2.getName():p1.getName()) %>";
   var iAmP1 = <%=me.equals(p1.getName())%>;

   // var boardSize = 500;

   var gridSize = <%=gridSize%>;
   var isRenju = game === <%= GridStateFactory.TB_RENJU %>;
   var renjuPhase = "<%=renjuPhaseStr%>";
   var renjuOfferedMoves = [<%=renjuOffersJs%>];  // persisted offers (for SELECTION)
   var renjuOfferList = [];                         // client picks (move-4 / BRANCH: 1=Branch A, up to 10=Branch B)
   var renjuSel = [];                               // SELECTION pick pair: [offered black 5th, white 6th]
   var drawArmed = false;                           // renju: DRAW? toggled on -> offer sent with next move/pass
   var boardCanvas = document.getElementById("board");
   var boardContext = boardCanvas.getContext("2d");
   var indentWidth = (boardCanvas.width / (gridSize + 3)) / 2;
   var indentHeight = (boardCanvas.height / (gridSize + 3)) / 2;
   // var stepX = boardSize / (gridSize - 1);
   // var stepY = boardSize / (gridSize - 1);
   var stepX = 2 * indentWidth;
   var stepY = 2 * indentHeight;
   var boardColor;
   var radius = stepX * 95 / 200;
   var boardSize = boardCanvas.width - indentWidth * 2;


   var drawUntilMove;
   var playedMove;
   var lastMove;
   var rated = <%= game.isRated()%>;
   var dPenteChoice = <%= game.getDPenteState() == 2 %>;
   var dPenteSwap = <%= game.didDPenteSwap()%>;
   var swap2passed = <%= game.didSwap2Pass()%>;

   var stoneColor = true;
   var trackingI = -1, trackingJ = -1;
   var iRadius = 6 * radius / 4;
   <%
      // remembered cycle preference (tbCycle) wins over the &cycle param; guests use the param only
      boolean tbCycleOn = request.getParameter("cycle") != null;
      try {
         String tbCycleUser = (String) request.getAttribute("name");
         if (tbCycleUser != null) {
            DSGPlayerData tbCycleData = dsgPlayerStorer.loadPlayer(tbCycleUser);
            if (tbCycleData != null) {
               for (DSGPlayerPreference tbCyclePref : dsgPlayerStorer.loadPlayerPreferences(tbCycleData.getPlayerID())) {
                  if ("tbCycle".equals(tbCyclePref.getName())) {
                     tbCycleOn = "true".equals(String.valueOf(tbCyclePref.getValue()));
                     break;
                  }
               }
            }
         }
      } catch (Exception tbCycleEx) {
         // fall back to the request param
      }
   %>
   var cycleCheck = <%= tbCycleOn %>;
   var cycleStr = <%= tbCycleOn ? "\"&cycle\"" : "\"\"" %>;
   var hideStr = "";

   var touching = false;

   document.onkeydown = leftRight;

   function init() {
      boardColor = getBoardColor(game);
      boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
      interactionContext.clearRect(0, 0, interactionCanvas.width, interactionCanvas.height);
      drawGrid(boardContext, boardColor, gridSize, true);
      interactionCanvas.addEventListener("click", boardClick, false);

      interactionCanvas.addEventListener("touchstart", touchStart, false);
      interactionCanvas.addEventListener("touchend", touchEnd, false);
      interactionCanvas.addEventListener("touchcancel", touchCancel, false);
      interactionCanvas.addEventListener("touchleave", touchEnd, false);
      interactionCanvas.addEventListener("touchmove", touchMove, false);
      interactionContext.scale(2, 2);

      drawUntilMove = moves.length;
      playedMove = -1;
      lastMove = moves[drawUntilMove - 1];

      // the checkbox is only rendered when it is the viewer's turn
      var cycleBox = document.getElementById("cycleCheck");
      if (cycleCheck && cycleBox) {
         cycleBox.checked = cycleCheck;
      }
   }

   function touchStart(evt) {
      touching = true;
      if (isTombstoneGame(game)) {
         stoneColor = (tsOwn !== -1 && tsDead === -1) ? 'dead' : (tombstoneCurrentPlayer(moves) === 2);
         tombstoneRedraw();
         return;
      }
      if (game === 63) {
         stoneColor = (((moves.length - 1) % 4) === 0);
      } else {
         stoneColor = ((moves.length % 2) === 1);
      }
      if ((drawUntilMove !== moves.length)) {
         let newMoves = moves.slice(0);
         if (game === 63) {
            if (c6Move1 > -1) {
               newMoves.push(c6Move1);
            }
         }
         if ((game === 57 || game === 67 || isSwap2) && moves.length === 0) {
            if (dPenteMove1 === -1) {
            } else if (dPenteMove2 === -1) {
               newMoves.push(dPenteMove1);
            } else if (dPenteMove3 === -1 || isSwap2) {
               newMoves.push(dPenteMove1);
               newMoves.push(dPenteMove2);
            } else {
               newMoves.push(dPenteMove1);
               newMoves.push(dPenteMove2);
               newMoves.push(dPenteMove3);
            }
         }
         if (isSwap2 && moves.length === 3 && dPenteChoice) {
            if (dPenteMove1 === -1) {
            } else {
               newMoves.push(dPenteMove1);
            }
         }
         if (game === 63) {
            stoneColor = (((moves.length - 1) % 4) === 0);
         } else {
            stoneColor = ((newMoves.length % 2) === 1);
         }
         resetAbstractBoard(abstractBoard);
         drawUntilMove = newMoves.length;
         replayGame(abstractBoard, newMoves, drawUntilMove);
         boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
         boardContext.fill();
         drawGrid(boardContext, boardColor, gridSize, true);
         drawGame();
         lastMove = moves[moves.length - 1];
         drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
         if (game === 63 && moves.length > 1) {
            lastMove = moves[moves.length - 2];
            drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
         }
      }

      // var rect = boardCanvas.getBoundingClientRect();
      // var offsetX = rect.left;
      // var offsetY = rect.top;
      // evt.preventDefault();
      var touch = evt.changedTouches[0];

      // var i = Math.floor((touch.clientX - indentWidth + stepX / 2 - offsetX) / stepX);
      // var j = Math.floor((touch.clientY - indentHeight + stepY / 2 - offsetY) / stepY);
      //
      // var x = touch.clientX - offsetX;
      // var y = touch.clientY - offsetY;

      // if (i >= 0 && i < gridSize && j >= 0 && j < gridSize) {
      //   evt.preventDefault();
      //   interactionContext.drawImage(boardCanvas, -x/2 , -y/2);
      // } else {
      //   interactionContext.clearRect(0, 0, interactionCanvas.width, interactionCanvas.height);
      // }


      // document.getElementById("messageBox").innerHTML = "Started X = " + (touch.clientX - offsetX) + " Y = " + (touch.clientY - offsetY);

   }

   function touchMove(evt) {
      let rect = boardCanvas.getBoundingClientRect();
      let offsetX = rect.left + indentWidth + 2 * stepX;
      let offsetY = rect.top + indentHeight + 2 * stepY;
      if (evt.touches.length > 1) {
         return;
      }
      evt.preventDefault();
      let touch = evt.changedTouches[0];
      let i = Math.floor((touch.clientX - indentWidth + stepX / 2 - offsetX) / stepX);
      let j = Math.floor((touch.clientY - indentHeight + stepY / 2 - offsetY) / stepY);

      // let i = Math.floor((touch.clientX - indentWidth - 2*stepX / 2 - offsetX) / stepX);
      // let j = Math.floor((touch.clientY - indentHeight - 2*stepY / 2 - offsetY) / stepY);

      let x = touch.clientX - offsetX;
      let y = touch.clientY - offsetY;

      if (i >= 0 && i < gridSize && j >= 0 && j < gridSize) {
         interactionContext.drawImage(boardCanvas, -x / 2, -y / 2);
         if (abstractBoard[i][j] === 0 && active === true) {
            if ((trackingI !== i) || (trackingJ !== j)) {
               drawInteractionStone(i, j, stoneColor);
            }
            interactionContext.drawImage(stoneCanvas, -x / 2, -y / 2);
         }
      } else {
         interactionContext.clearRect(0, 0, interactionCanvas.width, interactionCanvas.height);
      }
   }

   function touchCancel(evt) {
      interactionContext.clearRect(0, 0, interactionCanvas.width, interactionCanvas.height);
      if (isTombstoneGame(game)) {
         tombstoneRedraw();
         return;
      }
      playedMove = -1;
      c6Move2 = -1;
      dPenteMove3 = -1;
      if (game === 63 && moves.length > 1) {
         selectMove(drawUntilMove - 2);
      } else {
         selectMove(drawUntilMove - 1);
      }
   }

   function touchEnd(evt) {
      interactionContext.clearRect(0, 0, interactionCanvas.width, interactionCanvas.height);
      let rect = boardCanvas.getBoundingClientRect();
      let offsetX = rect.left + indentWidth + 2 * stepX;
      let offsetY = rect.top + indentHeight + 2 * stepY;
      // evt.preventDefault();
      let touch = evt.changedTouches[0];
      let i = Math.floor((touch.clientX - indentWidth + stepX / 2 - offsetX) / stepX);
      let j = Math.floor((touch.clientY - indentHeight + stepY / 2 - offsetY) / stepY);

      let x = touch.clientX - offsetX;
      let y = touch.clientY - offsetY;

      if (isTombstoneGame(game)) {
         if (i >= 0 && i < gridSize && j >= 0 && j < gridSize) {
            tombstoneCellClick(i, j);
         } else {
            tombstoneRedraw();
         }
         return;
      }

      if (i >= 0 && i < gridSize && j >= 0 && j < gridSize) {
         playedMove = j * gridSize + i;
         if (isRenju && (renjuPhase === "SELECTION" || renjuPhase === "BRANCH"
               || (renjuPhase === "SWAP" && moves.length === 4))) {
            var rMove = j * gridSize + i;
            if (renjuPhase !== "SELECTION") {
               playedMove = -1;                            // offer pick, not a played move
               // move-4 / BRANCH: collect 1 (Branch A) or up to 10 (Branch B) candidate stones
               if (abstractBoard[i][j] !== 0) return;       // only empty points
               var oi = renjuOfferList.indexOf(rMove);
               if (oi >= 0) {
                  renjuOfferList.splice(oi, 1);             // tap again removes
               } else if (renjuOfferList.length < 10) {
                  if (renjuOfferList.length >= 1 && renjuIsSymmetricDup(rMove)) {
                     alert("That move is symmetric to one you've already offered.");
                     return;
                  }
                  renjuOfferList.push(rMove);
               }
               renjuRenderOffers();
               return;
            } else { // SELECTION: tap 1 = offered black 5th; tap 2 = empty white 6th
               if (renjuSel.length === 0) {
                  if (renjuOfferedMoves.indexOf(rMove) < 0) return; // 1st must be offered
                  renjuSel.push(rMove);
               } else if (renjuSel.length === 1) {
                  if (abstractBoard[i][j] !== 0 || rMove === renjuSel[0]) return; // 2nd empty & distinct
                  renjuSel.push(rMove);
               } else {
                  renjuSel = [];                            // 3rd tap resets the pair
                  if (renjuOfferedMoves.indexOf(rMove) >= 0) renjuSel.push(rMove);
               }
               renjuRenderSelection();
               return;
            }
         }
         if (isRenju && (renjuPhase === "MOVE" || renjuPhase === "SWAP")) {
            var rCenter = Math.floor(gridSize / 2);
            var rRadius = renjuMoveRadius(moves.length);
            if (rRadius >= 0 &&
                (Math.abs(i - rCenter) > rRadius || Math.abs(j - rCenter) > rRadius)) {
               return; // outside the allowed central square for this opening move
            }
         }
         if (abstractBoard[i][j] === 0 && active === true && playedMove !== koMove) {
            let newMoves = moves.slice(0);
            if (game === 63) {
               if (c6Move1 > -1) {
                  newMoves.push(c6Move1);
                  c6Move2 = playedMove;
               } else {
                  c6Move1 = playedMove;
               }
            }
            if ((game === 57 || game === 67 || isSwap2) && moves.length === 0) {
               // alert("touch");
               if (dPenteMove1 === -1) {
                  dPenteMove1 = playedMove;
               } else if (dPenteMove2 === -1) {
                  newMoves.push(dPenteMove1);
                  dPenteMove2 = playedMove;
               } else if (dPenteMove3 === -1 || isSwap2) {
                  newMoves.push(dPenteMove1);
                  newMoves.push(dPenteMove2);
                  dPenteMove3 = playedMove;
               } else {
                  newMoves.push(dPenteMove1);
                  newMoves.push(dPenteMove2);
                  newMoves.push(dPenteMove3);
                  dPenteMove4 = playedMove;
               }
            }
            if (isSwap2 && moves.length === 3 && dPenteChoice) {
               if (dPenteMove1 === -1) {
                  dPenteMove1 = playedMove;
               } else {
                  newMoves.push(dPenteMove1);
                  dPenteMove2 = playedMove;
               }
            }
            newMoves.push(playedMove);
            resetAbstractBoard(abstractBoard);
            drawUntilMove = newMoves.length;
            replayGame(abstractBoard, newMoves, drawUntilMove);
            boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
            boardContext.fill();
            drawGrid(boardContext, boardColor, gridSize, true);
            drawGame();
            lastMove = moves[moves.length - 1];
            drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            if (game === 63 && moves.length > 1) {
               lastMove = moves[moves.length - 2];
               drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            }
         } else {
            playedMove = -1;
            c6Move1 = -1;
            c6Move2 = -1;
            dPenteMove1 = -1;
            dPenteMove2 = -1;
            dPenteMove3 = -1;
            dPenteMove4 = -1;

            resetAbstractBoard(abstractBoard);
            drawUntilMove = moves.length;
            replayGame(abstractBoard, moves, drawUntilMove);
            boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
            boardContext.fill();
            drawGrid(boardContext, boardColor, gridSize, true);
            drawGame();
            lastMove = moves[moves.length - 1];
            drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            if (game === 63 && moves.length > 1) {
               lastMove = moves[moves.length - 2];
               drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            }
            if (game === 63 && moves.length > 1) {
               selectMove(drawUntilMove - 2);
            } else {
               selectMove(drawUntilMove - 1);
            }
         }

         // document.getElementById("messageBox").innerHTML = "Recorded X = " + i + " Y = " + j;
      } else {
         playedMove = -1;
         c6Move2 = -1;
         dPenteMove4 = -1;
         if (game === 63 && moves.length > 1) {
            selectMove(drawUntilMove - 2);
         } else {
            selectMove(drawUntilMove - 1);
         }
      }


   }

   function renjuMoveRadius(n) {
      // half-width of the allowed central square by opening move number
      if (n === 0) return 0;   // move 1: center only
      if (n === 1) return 1;   // move 2: 3x3
      if (n === 2) return 2;   // move 3: 5x5
      if (n === 3) return 3;   // move 4: 7x7
      if (n === 4) return 4;   // move 5 (Branch A): 9x9
      return -1;               // move 6+: unrestricted
   }
   function renjuRedrawBoard() {
      resetAbstractBoard(abstractBoard);
      drawUntilMove = moves.length;
      replayGame(abstractBoard, moves, drawUntilMove);
      boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
      boardContext.fill();
      drawGrid(boardContext, boardColor, gridSize, true);
      drawGame();
   }
   // D4 board symmetries — mirror of SimpleGridState.rotateMove so the client
   // rejects symmetric 5th-move offers exactly as the server (offerFifthMove) does.
   // Symmetries are computed in ABSOLUTE coords (no fixed-centre offset): a symmetry
   // is an affine map g(p) = lin(p,r) + (tx,ty) that carries the placed-stone shape
   // onto itself, so off-centre point/axis symmetries are found too.
   var RENJU_ROTX = [1, 1, 1, 1, -1, -1, -1, -1];
   var RENJU_ROTY = [1, 1, -1, -1, -1, -1, 1, 1];
   var RENJU_ROTF = [0, 1, 0, 1, 0, 1, 0, 1];
   // Linear D4 part applied to ABSOLUTE coords (no centre offset). Returns [x1, y1].
   function renjuLin(x, y, r) {
      var x1 = x * RENJU_ROTX[r];
      var y1 = y * RENJU_ROTY[r];
      if (RENJU_ROTF[r]) { var t = x1; x1 = y1; y1 = t; }
      return [x1, y1];
   }
   // The position's stabilizer: every affine symmetry g(p)=lin(p,r)+(tx,ty) that maps
   // the placed set onto itself colour-preservingly. Returns a list of [r,tx,ty] triples
   // (always includes identity [0,0,0]). For an asymmetric shape it is just {identity}.
   function renjuStabilizer() {
      var placed = [];
      for (var x = 0; x < gridSize; x++) {
         for (var y = 0; y < gridSize; y++) {
            if (abstractBoard[x][y] > 0) placed.push([x, y, abstractBoard[x][y]]);
         }
      }
      var stab = [];
      if (placed.length === 0) { stab.push([0, 0, 0]); return stab; }
      var p0 = placed[0], c0 = p0[2];
      for (var r = 0; r < 8; r++) {
         var l0 = renjuLin(p0[0], p0[1], r);
         for (var q = 0; q < placed.length; q++) {
            if (placed[q][2] !== c0) continue;
            // translation that sends lin(p0,r) onto a same-colour placed stone q
            var tx = placed[q][0] - l0[0];
            var ty = placed[q][1] - l0[1];
            var ok = true;
            for (var i = 0; i < placed.length && ok; i++) {
               var li = renjuLin(placed[i][0], placed[i][1], r);
               var X = li[0] + tx, Y = li[1] + ty;
               if (X < 0 || X >= gridSize || Y < 0 || Y >= gridSize
                     || abstractBoard[X][Y] !== placed[i][2]) {
                  ok = false;
               }
            }
            if (ok) {
               var found = false;
               for (var s = 0; s < stab.length; s++) {
                  if (stab[s][0] === r && stab[s][1] === tx && stab[s][2] === ty) { found = true; break; }
               }
               if (!found) stab.push([r, tx, ty]);
            }
         }
      }
      return stab;
   }
   // Apply an affine transform [r,tx,ty] to a board index. Bounds guard: an image that
   // leaves the board returns the sentinel -1 (prevents row wraparound false dups).
   function renjuApplyTransform(move, t) {
      var l = renjuLin(move % gridSize, Math.floor(move / gridSize), t[0]);
      var X = l[0] + t[1], Y = l[1] + t[2];
      if (X >= 0 && X < gridSize && Y >= 0 && Y < gridSize) return X + Y * gridSize;
      return -1;
   }
   // True if `move` is symmetric (under the position's stabilizer) to an offer already placed.
   function renjuIsSymmetricDup(move) {
      var stab = renjuStabilizer();
      for (var s = 0; s < stab.length; s++) {
         var img = renjuApplyTransform(move, stab[s]);
         if (img >= 0 && renjuOfferList.indexOf(img) >= 0) {
            return true;
         }
      }
      return false;
   }
   function renjuRenderOffers() {
      renjuRedrawBoard();
      if (renjuOfferList.length === 1) {
         // a lone stone is the real move 5 (Branch A) -> solid black
         var m = renjuOfferList[0];
         drawStone(m % gridSize, Math.floor(m / gridSize), 2);
      } else {
         // 2+ are the Branch B offer candidates -> translucent black (like Go dead stones)
         for (var k = 0; k < renjuOfferList.length; k++) {
            drawDeadStone(renjuOfferList[k], 2);
         }
      }
      var cnt = document.getElementById('renjuOfferCount');
      if (cnt) cnt.innerText = renjuOfferList.length + "/10";
   }
   function renjuRenderSelection() {
      renjuRedrawBoard();
      if (renjuSel.length === 0) {
         // nothing picked yet -> show all 10 offered candidates as translucent black
         for (var k = 0; k < renjuOfferedMoves.length; k++) {
            drawDeadStone(renjuOfferedMoves[k], 2);
         }
      } else {
         // a black 5th is chosen -> hide the 9 unchosen offers; draw only the pick(s)
         var m5 = renjuSel[0];
         drawStone(m5 % gridSize, Math.floor(m5 / gridSize), 2); // chosen black 5th -> solid black
         if (renjuSel.length >= 2) {
            // your white 6th -> solid white
            var m6 = renjuSel[1];
            drawStone(m6 % gridSize, Math.floor(m6 / gridSize), 1);
         }
      }
   }

   function boardClick(e) {
      if (touching) {
         return;
      }
      if (currentMove !== -1) {
         let cell = document.getElementById('' + currentMove);
         cell.style.background = '#FFF';
      }
      currentMove = -1;
      let rect = boardCanvas.getBoundingClientRect();
      let offsetX = rect.left;
      let offsetY = rect.top;
      let i = Math.floor((e.clientX - indentWidth - 2 * stepX / 2 - offsetX) / stepX);
      let j = Math.floor((e.clientY - indentHeight - 2 * stepY / 2 - offsetY) / stepY);
      if (isTombstoneGame(game)) {
         if (i >= 0 && i < gridSize && j >= 0 && j < gridSize) tombstoneCellClick(i, j);
         return;
      }
      if (i >= 0 && i < gridSize && j >= 0 && j < gridSize) {
         if ((drawUntilMove !== moves.length)) {
            resetAbstractBoard(abstractBoard);
            drawUntilMove = moves.length;
            replayGame(abstractBoard, moves, drawUntilMove);
            boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
            boardContext.fill();
            drawGrid(boardContext, boardColor, gridSize, true);
            drawGame();
            lastMove = moves[moves.length - 1];
            drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            if (game === 63 && moves.length > 1) {
               lastMove = moves[moves.length - 2];
               drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            }
            document.getElementById("movesTable").scrollTop = document.getElementById("movesTable").scrollHeight;
         }
         playedMove = j * gridSize + i;
         // alert("" + i + " and " + j + " and gridsize " + gridSize);
         if (isRenju && (renjuPhase === "SELECTION" || renjuPhase === "BRANCH"
               || (renjuPhase === "SWAP" && moves.length === 4))) {
            var rMove = j * gridSize + i;
            if (renjuPhase !== "SELECTION") {
               playedMove = -1;                            // offer pick, not a played move
               // move-4 / BRANCH: collect 1 (Branch A) or up to 10 (Branch B) candidate stones
               if (abstractBoard[i][j] !== 0) return;       // only empty points
               var oi = renjuOfferList.indexOf(rMove);
               if (oi >= 0) {
                  renjuOfferList.splice(oi, 1);             // click again removes
               } else if (renjuOfferList.length < 10) {
                  if (renjuOfferList.length >= 1 && renjuIsSymmetricDup(rMove)) {
                     alert("That move is symmetric to one you've already offered.");
                     return;
                  }
                  renjuOfferList.push(rMove);
               }
               renjuRenderOffers();
               return;
            } else { // SELECTION: tap 1 = offered black 5th; tap 2 = empty white 6th
               if (renjuSel.length === 0) {
                  if (renjuOfferedMoves.indexOf(rMove) < 0) return; // 1st must be offered
                  renjuSel.push(rMove);
               } else if (renjuSel.length === 1) {
                  if (abstractBoard[i][j] !== 0 || rMove === renjuSel[0]) return; // 2nd empty & distinct
                  renjuSel.push(rMove);
               } else {
                  renjuSel = [];                            // 3rd tap resets the pair
                  if (renjuOfferedMoves.indexOf(rMove) >= 0) renjuSel.push(rMove);
               }
               renjuRenderSelection();
               return;
            }
         }
         if (isRenju && (renjuPhase === "MOVE" || renjuPhase === "SWAP")) {
            var rCenter = Math.floor(gridSize / 2);
            var rRadius = renjuMoveRadius(moves.length);
            if (rRadius >= 0 &&
                (Math.abs(i - rCenter) > rRadius || Math.abs(j - rCenter) > rRadius)) {
               return; // outside the allowed central square for this opening move
            }
         }
         if (abstractBoard[i][j] === 0 && active === true && playedMove !== dPenteMove1 && playedMove !== dPenteMove2 && playedMove !== dPenteMove3 && playedMove !== dPenteMove4) {
            let newMoves = moves.slice(0);
            if (game === 63) {
               if (c6Move1 > -1) {
                  newMoves.push(c6Move1);
                  c6Move2 = playedMove;
               } else {
                  c6Move1 = playedMove;
               }
            }
            if ((game === 57 || game === 67 || isSwap2) && moves.length === 0) {
               // alert("click");
               if (dPenteMove1 === -1) {
                  dPenteMove1 = playedMove;
               } else if (dPenteMove2 === -1) {
                  newMoves.push(dPenteMove1);
                  dPenteMove2 = playedMove;
               } else if (dPenteMove3 === -1 || isSwap2) {
                  newMoves.push(dPenteMove1);
                  newMoves.push(dPenteMove2);
                  dPenteMove3 = playedMove;
               } else {
                  newMoves.push(dPenteMove1);
                  newMoves.push(dPenteMove2);
                  newMoves.push(dPenteMove3);
                  dPenteMove4 = playedMove;
               }
            }
            if (isSwap2 && moves.length === 3 && dPenteChoice) {
               if (dPenteMove1 === -1) {
                  dPenteMove1 = playedMove;
               } else {
                  newMoves.push(dPenteMove1);
                  dPenteMove2 = playedMove;
               }
            }
            newMoves.push(playedMove);
            resetAbstractBoard(abstractBoard);
            drawUntilMove = newMoves.length;
            // alert("peep");
            replayGame(abstractBoard, newMoves, drawUntilMove);
            boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
            boardContext.fill();
            drawGrid(boardContext, boardColor, gridSize, true);
            drawGame();
            lastMove = moves[moves.length - 1];
            drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            if (game === 63 && moves.length > 1) {
               lastMove = moves[moves.length - 2];
               drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            }
         } else {
            playedMove = -1;
            c6Move1 = -1;
            c6Move2 = -1;
            dPenteMove1 = -1;
            dPenteMove2 = -1;
            dPenteMove3 = -1;
            dPenteMove4 = -1;
            if (game === 63 && moves.length > 1) {
               selectMove(drawUntilMove - 2);
            } else {
               selectMove(drawUntilMove - 1);
            }
         }
      }
   }


   function drawInteractionStone(i, j, color) {
      trackingI = i;
      trackingJ = j;
      stoneContext.clearRect(0, 0, stoneCanvas.width, stoneCanvas.height);
      let centerX = indentWidth + stepX * (i + 1) + stepX / 2;
      let centerY = indentHeight + stepY * (j + 1) + stepY / 2;
      stoneContext.save();
      stoneContext.beginPath();
      stoneContext.fillStyle = 'white';
      stoneContext.strokeStyle = "#FFF";
      stoneContext.lineWidth = 2;
      stoneContext.moveTo(0, centerY);
      stoneContext.lineTo(stoneCanvas.width, centerY);
      stoneContext.moveTo(centerX, 0);
      stoneContext.lineTo(centerX, stoneCanvas.height);
      stoneContext.stroke();
      // stoneContext.fill();
      stoneContext.closePath();
      stoneContext.beginPath();
      stoneContext.arc(centerX, centerY, iRadius, 0, Math.PI * 2, true);
      if (color === true) {
         stoneContext.fillStyle = 'black';
      } else {
         stoneContext.fillStyle = 'white';
      }
      centerX -= iRadius / 8;
      centerY -= iRadius / 8;
      stoneContext.shadowColor = 'DimGray';
      stoneContext.shadowBlur = 1;
      stoneContext.shadowOffsetX = iRadius / 8;
      stoneContext.shadowOffsetY = iRadius / 8;
      if (color === 'dead') {
         let gradient = stoneContext.createRadialGradient(centerX, centerY, iRadius / 8, centerX, centerY, iRadius);
         gradient.addColorStop(0, TOMBSTONE_DEAD_FILL_LIGHT);
         gradient.addColorStop(1, TOMBSTONE_DEAD_FILL_DARK);
         stoneContext.fillStyle = gradient;
      } else if (color) {
         let gradient = stoneContext.createRadialGradient(centerX, centerY, iRadius / 8, centerX, centerY, iRadius);
         gradient.addColorStop(0, 'Grey');
         gradient.addColorStop(1, 'Black');
         stoneContext.fillStyle = gradient;
      } else {
         let gradient = stoneContext.createRadialGradient(centerX, centerY, 2 * iRadius / 4, centerX, centerY, iRadius);
         gradient.addColorStop(0, 'White');
         gradient.addColorStop(1, 'Gainsboro');
         stoneContext.fillStyle = gradient;
      }
      stoneContext.fill();
      if (color === 'dead') {
         // outline in the placing player's colour (1 = white, 2 = black)
         var deadOutline = tombstoneDeadOutline(tombstoneCurrentPlayer(moves));
         if (deadOutline !== null) {
            stoneContext.shadowColor = 'transparent';
            stoneContext.beginPath();
            stoneContext.arc(centerX + iRadius / 8, centerY + iRadius / 8, iRadius - iRadius / 16, 0, Math.PI * 2, true);
            stoneContext.lineWidth = Math.max(1.5, iRadius / 8);
            stoneContext.strokeStyle = deadOutline;
            stoneContext.stroke();
         }
      }
      // boardContext.lineWidth = 5;
      // boardContext.strokeStyle = '#003300';
      // boardContext.stroke();
      stoneContext.closePath();
      stoneContext.restore();
   }


   function replayGame(abstractBoard, movesList, until) {
      replayMoves(abstractBoard, movesList, until);
      // document.getElementById("messageBox").innerHTML = "message";
      if (until <= moves.length) {
         if ((game !== 63 && messageMoveNums.indexOf(until) !== -1) || (game === 63 && messageMoveNums.indexOf(until - 2) !== -1)) {
            let msgIdx;
            if (game === 63) {
               msgIdx = until - 2;
            } else {
               msgIdx = until;
            }
            const msgAt = messageMoveNums.indexOf(msgIdx);
            const who = messageAuthors[msgAt];
            document.getElementById("messageBox").innerHTML = (who ? "<b>" + who + "</b>: " : "") + messages[msgAt].replace("[host]", window.location.host);
         } else {
            document.getElementById("messageBox").innerHTML = "";
         }
      }
   }

   function goBack() {
      if (isTombstoneGame(game)) {
         if (moves.length > 0) selectMove(tombstoneStep(moves, drawUntilMove, -1) - 1);
         return;
      }
      if (drawUntilMove > 1) {
         if (game === 63 && drawUntilMove > 1) {
            if ((drawUntilMove % 2) === 1) {
               drawUntilMove = drawUntilMove - 1;
            }
            c6Move1 = -1;
            c6Move2 = -1;
         }
         if ((game === 57 || game === 67 || isSwap2) && moves.length === 0) {
            drawUntilMove = 2;
            dPenteMove4 = -1;
            dPenteMove3 = -1;
            dPenteMove2 = -1;
            dPenteMove1 = -1;
         }
         drawUntilMove = drawUntilMove - 1;
         boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
         drawGrid(boardContext, boardColor, gridSize, true);
         replayGame(abstractBoard, moves, drawUntilMove);
         drawGame();
         lastMove = moves[drawUntilMove - 1];
         drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
         if (game === 63 && drawUntilMove > 1) {
            lastMove = moves[drawUntilMove - 2];
            drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            selectMove(drawUntilMove - 2);
         } else {
            selectMove(drawUntilMove - 1);
         }
      }
   }

   function goForward() {
      if (isTombstoneGame(game)) {
         if (moves.length > 0) selectMove(tombstoneStep(moves, drawUntilMove, 1) - 1);
         return;
      }
      if (drawUntilMove < moves.length) {
         drawUntilMove = drawUntilMove + 1;
         if (game === 63 && drawUntilMove > 1) {
            drawUntilMove = drawUntilMove + 1;
         }
         boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
         drawGrid(boardContext, boardColor, gridSize, true);
         replayGame(abstractBoard, moves, drawUntilMove);
         drawGame();
         lastMove = moves[drawUntilMove - 1];
         drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
         if (game === 63 && drawUntilMove > 1) {
            lastMove = moves[drawUntilMove - 2];
            drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
            selectMove(drawUntilMove - 2);
         } else {
            selectMove(drawUntilMove - 1);
         }
      }
   }

   function submit() {
      <% if (amIaPlayer) { %>
      if (typeof tbNotesBeforeSubmit === 'function' && tbNotesBeforeSubmit(submit)) return;
      <% } %>
      if (playedMove === -1) {
         alert("No move played yet");
      } else if (game === 63 && c6Move2 < 0) {
         alert("You have to place 2 stones for Connect6");
      } else if (game === 63 && c6Move2 > -1) {
         if ((c6Move1 > -1) && (c6Move1 < 361) && (c6Move2 > -1) && (c6Move2 < 361) && (moves.indexOf(c6Move1) == -1) && (moves.indexOf(c6Move2) == -1) && (c6Move1 != c6Move2)) {
            window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
            cycleStr + hideStr + "&moves=" + c6Move1 + "," + c6Move2 + "&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
         )
            ;
         } else {
            alert("Invalid Connect6 moves detected, please (reload and) try again");
         }
      } else if ((game === 57 || game === 67) && moves.length === 0 && (dPenteMove1 === -1 || dPenteMove2 === -1 || dPenteMove3 === -1 || dPenteMove4 === -1)) {
         alert("You have to place 4 stones for D-Pente");
      } else if ((game === 57 || game === 67) && moves.length === 0) {
         if ((dPenteMove1 !== dPenteMove2) && (dPenteMove2 !== dPenteMove3) && (dPenteMove3 !== dPenteMove1) &&
            (dPenteMove1 !== dPenteMove4) && (dPenteMove2 !== dPenteMove4) && (dPenteMove3 !== dPenteMove4)) {
            window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
            cycleStr + hideStr + "&moves=" + dPenteMove1 + "," + dPenteMove2 + "," + dPenteMove3 + "," + dPenteMove4 + "&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
         )
            ;
         } else {
            alert("Invalid D-Pente moves detected, please (reload and) try again");
         }
      } else if (isSwap2 && moves.length === 0) {
         if ((dPenteMove1 !== dPenteMove2) && (dPenteMove2 !== dPenteMove3) && (dPenteMove3 !== dPenteMove1)) {
            window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
            cycleStr + hideStr + "&moves=" + dPenteMove1 + "," + dPenteMove2 + "," + dPenteMove3 + "&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
         )
            ;
         } else {
            alert("Invalid Swap2-Pente moves detected, please (reload and) try again");
         }
      } else {
         window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
         cycleStr + hideStr + "&moves=" + playedMove + "&message=" + encodeURIComponent(document.getElementById('message').value) + drawOfferParam(), "_self"
      )
         ;
      }
   }

   function tombstoneRedraw() {
      var codes = moves.concat(tombstonePreviewCodes(tsOwn, tsDead));
      resetAbstractBoard(abstractBoard);
      drawUntilMove = codes.length;
      replayGame(abstractBoard, codes, drawUntilMove);
      boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
      boardContext.fill();
      drawGrid(boardContext, boardColor, gridSize, true);
      drawGame();
      tombstoneDrawLastMarks(moves, moves.length);
      tombstoneUpdateButton();
   }

   function tombstoneCellClick(i, j) {
      if (!active) {
         selectMove(moves.length - 1);
         return;
      }
      tombstoneRedraw();
      var s = tombstoneTbClick(tsOwn, tsDead, j * gridSize + i, abstractBoard[i][j]);
      tsOwn = s.tsOwn;
      tsDead = s.tsDead;
      tombstoneRedraw();
   }

   function tombstoneButton() {
      var st = tombstoneTbButtonState(tsOwn, tsDead);
      if (st.action === 'ownPass') {
         tsOwn = TOMBSTONE_OWN_PASS;
         tombstoneRedraw();
         return;
      }
      window.open("/gameServer/tb/game?command=move&gid=" + <%=game.getGid()%> +
         cycleStr + hideStr + "&moves=" + tombstoneSubmitMoves(tsOwn, tsDead) + "&message=" + encodeURIComponent(document.getElementById('message').value), "_self");
   }

   function tombstoneUpdateButton() {
      var el = document.getElementById('tombstoneBtnLabel');
      if (el) el.textContent = tombstoneTbButtonState(tsOwn, tsDead).label;
   }

   function submitPass() {
      window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
      cycleStr + hideStr + "&moves=" + (gridSize * gridSize) + "&message=" + encodeURIComponent(document.getElementById('message').value) + drawOfferParam(), "_self"
   )
      ;
   }

   function toggleDrawOffer() {
      drawArmed = !drawArmed;
      var btn = document.getElementById('drawOfferBtn');
      var note = document.getElementById('drawOfferNote');
      if (drawArmed) {
         btn.style.backgroundColor = 'green';
         note.style.display = 'inline';
      } else {
         btn.style.backgroundColor = '';
         note.style.display = 'none';
      }
   }

   function drawOfferParam() {
      return drawArmed ? "&drawOffer=true" : "";
   }

   function acceptDraw() {
      window.open("/gameServer/tb/game?command=acceptDraw&gid=" + <%=game.getGid()%>, "_self");
   }

   function dPentePlayAsP1() {
      if (playedMove === -1) {
         alert("You have to place a stone if you choose to play as P1.");
      } else {
         window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
         cycleStr + hideStr + "&moves=1," + playedMove + "&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
      )
         ;
      }
   }

   function dPentePlayAsP2() {
      if (playedMove > -1) {
         alert("You placed a stone. Remove it first if you choose to play as P2.");
      } else {
         window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
         cycleStr + hideStr + "&moves=0&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
      )
         ;
      }
   }

   function swap2PlayAsP1() {
      if (playedMove > -1) {
         alert("You placed a stone. Remove it first if you choose to play as P1.");
      } else {
         window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
         cycleStr + hideStr + "&moves=0&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
      )
         ;
      }
   }

   function swap2PlayAsP2() {
      if (playedMove === -1) {
         alert("You have to place a stone if you choose to play as P2.");
      } else {
         window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
         cycleStr + hideStr + "&moves=1," + playedMove + "&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
      )
         ;
      }
   }

   function swap2pass() {
      if (dPenteMove1 !== dPenteMove2 && dPenteMove1 !== -1 && dPenteMove2 !== -1) {
         window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
         cycleStr + hideStr + "&moves=2," + dPenteMove1 + "," + dPenteMove2 + "&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
      )
         ;
      } else {
         alert("You decided to pass the choice to swap to P1, you need to play 2 stones to do so");
      }
   }

   function renjuPost(action, moveStr) {
      window.open("/gameServer/tb/game?command=move&gid="+<%=game.getGid()%>+
      cycleStr + hideStr + "&renjuAction=" + action + "&moves=" + moveStr +
      "&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
   )
      ;
   }
   function renjuSwapYes() {
      // Swapping takes over your opponent's side — you do NOT place any stone.
      if (playedMove >= 0 || renjuOfferList.length > 0) {
         alert("Don't place a stone when swapping — clear it first.");
         return;
      }
      renjuPost("swap", "1");
   }
   function renjuSwapNo()  {
      // Decline the swap and play your own next opening stone (one request).
      if (!(playedMove >= 0)) {
         alert("Place your next move before choosing not to swap.");
         return;
      }
      renjuPost("move", "" + playedMove);
   }
   // Branch decision (move 4 / post-take-over BRANCH): place 1 stone (continue =
   // Branch A move 5, inside the 9×9 center) or 10 stones (offer = Branch B). The
   // server infers the branch from the count and the swap-decline from the phase.
   function renjuMoveBranch() {
      var n = renjuOfferList.length;
      if (n === 1) {
         var c = Math.floor(gridSize / 2);
         var x = renjuOfferList[0] % gridSize, y = Math.floor(renjuOfferList[0] / gridSize);
         if (Math.abs(x - c) > 4 || Math.abs(y - c) > 4) {
            alert("A single (continue) stone must be inside the 9×9 center.");
            return;
         }
      } else if (n !== 10) {
         alert("Place 1 stone to continue, or 10 stones to offer (currently " + n + ").");
         return;
      }
      renjuPost("move", renjuOfferList.join(","));
   }
   function renjuSelect() {
      if (renjuSel.length !== 2) {
         alert("Tap the offered black 5th move, then tap an empty point for your white 6th.");
         return;
      }
      renjuPost("select", renjuSel[0] + "," + renjuSel[1]);
   }

   function resign() {
      window.open("/gameServer/tb/resign?command=confirm&gid=" +<%=game.getGid()%>, "_self");
   }

   function requestCancel() {
      window.open("/gameServer/tb/cancel?command=confirm&sid="+<%= set.getSetId() %>+
      "&gid="+<%=game.getGid()%>+
      "&message=" + encodeURIComponent(document.getElementById('message').value), "_self"
   )
      ;
   }

   function requestUndo() {
      window.open("/gameServer/tb/game?command=requestUndo&gid=" +<%=game.getGid()%>, "_self");
   }

   init();
   replayGame(abstractBoard, moves, moves.length);
   drawGame();
   if (isTombstoneGame(game)) {
      if (moves.length > 0) selectMove(moves.length - 1);
      tombstoneUpdateButton();
   } else {
   lastMove = moves[drawUntilMove - 1];
   drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
   if (game === 63 && moves.length > 1) {
      lastMove = moves[drawUntilMove - 2];
      drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
      selectMove(drawUntilMove - 2);
   } else {
      selectMove(drawUntilMove - 1);
   }
   }
   document.getElementById("movesTable").scrollTop = document.getElementById("movesTable").scrollHeight;
   if (isRenju && renjuPhase === "SELECTION") {
      renjuRenderSelection();
   }
</script>


<%
   int gameId = game.getGame();
   if ("rainwolf".equals(meData.getName()) && !GridStateFactory.isTombstone(gameId) && gameId != GridStateFactory.CONNECT6 && gameId != GridStateFactory.SPEED_CONNECT6 && gameId != GridStateFactory.TB_CONNECT6) { %>
<tr>
   <td>

      <script type="text/javascript">
         gameStr = "<%=(((gameId % 2) == 0)?"Speed ":"")+GridStateFactory.getGameName(gameId) %>";
         coordinateAlphas = ["A", "B", "C", "D", "E", "F", "G", "H", "J", "K", "L", "M", "N", "O", "P", "Q", "R", "S", "T"];
      </script>
      <script language="javascript" src="<%= request.getContextPath() %>/gameServer/js/database.js"></script>
      <a class="button" href="javascript:search2();"><span style="color:white">Search the DB</span></a>
      <form name="data_form">
         <input type="hidden" name="response_format"
                value="org.pente.gameDatabase.SimpleHtmlGameStorerSearchResponseFormat">
         <input type="hidden" name="moves" value="K10,L10,">
         <input type="hidden" name="game" value="Pente">
         <input type="hidden" name="results_order" value="2">
         <input type="hidden" name="zippedPartNumParam" value="0">
      </form>
      <form name="filter_options_data">
         <% if ("rainwolf".equals(p1.getName())) { %>
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.PLAYER_1_NAME_PARAM%>"
                value="">
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.PLAYER_2_NAME_PARAM%>"
                value="<%=p2.getName()%>">
         <% } else { %>
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.PLAYER_1_NAME_PARAM%>"
                value="<%=p1.getName()%>">
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.PLAYER_2_NAME_PARAM%>"
                value="">
         <% } %>
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.AFTER_DATE_PARAM %>" value="">
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.BEFORE_DATE_PARAM %>" value="">
         <input type="hidden" name="selectWinner" value="0">
      </form>
      <form name="filter_data">
         <input type="hidden" name="startGameNum" value="0">
      </form>
      &nbsp;
      <br>
      <br>

   </td>
</tr>
<tr>
   <td>

      <%}%>

      <a href="/gameServer/tbpgn.jsp?g=<%= game.getGid() %>">Text (PGN)</a> version.

   </td>
</tr>

</table>
<br><br>

<%@ include file="../end.jsp" %>
