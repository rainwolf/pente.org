<%@ page import="org.pente.game.*,
                 org.pente.gameServer.core.*,
                 org.pente.turnBased.web.*,
                 org.pente.turnBased.*,
                 org.pente.gameDatabase.*,
                 java.net.URLEncoder,
                 com.jivesoftware.base.*,
                 com.jivesoftware.base.filter.*,
                 java.text.*,
                 java.util.*" %>

<%
   com.jivesoftware.base.FilterChain filters =
      new com.jivesoftware.base.FilterChain(
         null, 1, new com.jivesoftware.base.Filter[]{
         new HTMLFilter(), new URLConverter(), new TBEmoticon(), new Newline()},
         new long[]{1, 1, 1, 1});

   GameData game = (GameData) request.getAttribute("game");
   TBGame tbGame = (TBGame) request.getAttribute("tbGame");
   int gameId = GridStateFactory.getGameId(game.getGame()) + 50;//add 50 for tb
   boolean isTombstone = TombstoneTurnRows.isTombstoneGameName(game.getGame());

   String moves = "";
   for (int i = 0; i < game.getNumMoves(); i++) {
      moves += game.getMove(i) + ",";
   }
   if (game.getNumMoves() == 0) {
      moves = ",";
   }


   boolean turnBased = false;
   String timer = "";
// if (game.getEvent() != null && game.getEvent().equals("Turn-based Game") &&
   if (tbGame != null) {
      timer = game.getInitialTime() + " days/move";
      turnBased = true;
   } else if (game.getTimed()) {
      timer = game.getInitialTime() + "/" + game.getIncrementalTime();
   } else {
      timer = "No";
   }
   int height = 550;
   int width = 700;
   if (request.getParameter("h") != null) {
      try {
         height = Integer.parseInt(request.getParameter("h"));
         height -= 50; // for bottom buttons
      } catch (NumberFormatException n) {
      }
   }
   if (request.getParameter("w") != null) {
      try {
         width = Integer.parseInt(request.getParameter("w"));
      } catch (NumberFormatException n) {
      }
   }
%>

<% pageContext.setAttribute("title", "Game"); %>
<% pageContext.setAttribute("leftNav", "false"); %>
<%@ include file="begin.jsp" %>

<%
   String version = globalResources.getAppletVersion();


   String setStatus = "";
   String otherGame = "";
   boolean tbNotesSeat = false; // real seat check by player id: parents of kids are excluded
   if (turnBased) {
      TBSet set = tbGame.getTbSet();
      if (set.isDraw()) {
         setStatus = "draw";
      } else if (set.isCancelled()) {
         setStatus = "cancelled";
      } else if (set.isCompleted()) {
         long wPid = set.getWinnerPid();
         if (wPid == game.getPlayer1Data().getUserID()) {
            setStatus = game.getPlayer1Data().getUserIDName() + " wins";
         } else if (wPid == game.getPlayer2Data().getUserID()) {
            setStatus = game.getPlayer2Data().getUserIDName() + " wins";
         }
      }
      if (set.isTwoGameSet() && set.isCompleted()) {
         otherGame = Long.toString(set.getOtherGame(tbGame.getGid()).getGid());
      }
   }

   String messages = "";
   String moveNums = "";
   String seqNums = "";
   String dates = "";
   String tmpMsgs = "";
   String players = ""; //indicates which seat made message
   String messageAuthors = "";
   boolean showMessages = false;
   DSGPlayerData meData = dsgPlayerStorer.loadPlayer(me);
   tbNotesSeat = turnBased && (game.getPlayer1Data().getUserID() == meData.getPlayerID() ||
      game.getPlayer2Data().getUserID() == meData.getPlayerID());

   if (turnBased &&
      (game.getPlayer1Data().getUserID() == meData.getPlayerID() ||
         game.getPlayer2Data().getUserID() == meData.getPlayerID() ||
         Boolean.TRUE.equals(request.getAttribute(org.pente.gameServer.kids.KidParentAccess.REQUEST_ATTR)))) {

      showMessages = true;

      String tbP1Name = dsgPlayerStorer.loadPlayer(tbGame.getPlayer1Pid()).getName();
      String tbP2Name = dsgPlayerStorer.loadPlayer(tbGame.getPlayer2Pid()).getName();
      final com.jivesoftware.base.FilterChain msgFilters = filters;
      for (TBMessageThread.Entry entry : TBMessageThread.entries(tbGame,
            m -> m.getMessage().length() == 1 // bug in URLConverter
                  ? m.getMessage()
                  : MessageEncoder.encodeMessage(msgFilters.applyFilters(0, m.getMessage())),
            tbP1Name, tbP2Name, "<b>%s</b>: ", "<br>")) {
         messages += "\"" + entry.text + "\",";
         seqNums += entry.seqNbr + ",";
         moveNums += (entry.moveNum + (tbGame.getGame() == GridStateFactory.TB_CONNECT6 ? 2 : 0)) + ",";
         dates += entry.date + ",";
         players += (entry.authorSeat == 2 ? "2" : "1") + ",";
         messageAuthors += "\"" + (entry.authorSeat == 1 ? tbP1Name : entry.authorSeat == 2 ? tbP2Name : "") + "\",";
      }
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
   }

   String attach = (String) request.getAttribute("attach");
   if (attach == null) {
      attach = "true";
   }
   String color = request.getParameter("color");
   if (color == null) {
      color = "#ffffff";
   }

   // Go and renju are black-first: player 1 plays black (pente variants give
   // player 1 white), so the name cells below key their colors off this flag.
   boolean p1Black = gameId == GridStateFactory.TB_GO || gameId == GridStateFactory.TB_GO9 || gameId == GridStateFactory.TB_GO13 || gameId == GridStateFactory.TB_RENJU;
   int gridSize = 19;
   if (gameId == GridStateFactory.TB_GO9) {
      gridSize = 9;
   } else if (gameId == GridStateFactory.TB_GO13) {
      gridSize = 13;
   } else if (gameId == GridStateFactory.TB_RENJU) {
      gridSize = 15;
   }
%>



<table align="left" width="100%" border="0" colspacing="1" colpadding="1">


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
   } else {
   %>
   <br>
   <!-- <ul>
             <li>Tap anywhere on the board and the game will reset to its final state.
             </li>
             <li>The cells in the table of moves are clickable.
             </li>
             <li>Report any bugs <a href="http://www.pente.org/gameServer/forums/thread.jspa?forumID=5&threadID=230550">here</a>.
             </li>
   </ul>
    -->
   <tr>
      <td>
         <table>
            <tr>
               <td valign="top" width="70%">
                  <canvas id="board" width="600" height="600"></canvas>

                  <br>
                  <div id="scoreBox" style="width:550px; height:auto; "></div>
                  <br>
                  <br>
                  <div id="messageBox" style="width:550px; height:auto; background: #cf9;"></div>
                  <% if (tbNotesSeat) { %>
                  <div id="tbNotesViewBox" style="display:none; width:550px; margin-top:10px;">
                     <div style="font-weight:bold; margin-bottom:4px;">Your private notes</div>
                     <div id="tbNotesViewText" style="box-sizing:border-box; max-height:200px; overflow:auto; white-space:pre-wrap; word-wrap:break-word; padding:6px; font:13px/1.35 Verdana, Arial, Helvetica, sans-serif; border:1px solid #999; border-radius:3px; background:#f2f2f2; color:#444;"></div>
                     <div style="font-size:11px; color:#666; margin-top:2px;">Only you can see them.</div>
                  </div>
                  <script src="/gameServer/js/tbNotes.js?v=<%= new java.io.File(String.valueOf(application.getRealPath("/gameServer/js/tbNotes.js"))).lastModified() %>"></script>
                  <script>if (window.tbNotesViewInit) tbNotesViewInit(<%= game.getGameID() %>);</script>
                  <% } %>
                  <br>
                  <% if (gameId == GridStateFactory.TB_GO) { %>
                  <a class="boldbuttons" href="javascript:reDrawTerritories();"
                     style="margin-right:5px;"><span>Draw territory</span></a>
                  <%--</div>--%>
                  <%--<div class="buttonwrapper" style="margin-top:5px; width:580px;">--%>

                  <% } %>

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
                                          <%= (((gameId % 2) == 0) ? "Speed-" : "") + GridStateFactory.getGameName(gameId) %>
                                       </b>
                                    </font>
                                 </td>
                              </tr>
                              <tr>
                                 <td width="10%"></td>
                                 <td width="45%" align="center" bgcolor="#<%=(!p1Black?"FFFFFF":"000000")%>">
                                    <b><font
                                       color="<%=(!p1Black?"black":"white")%>"><%=game.getPlayer1Data().getUserIDName()%>
                                    </font>
                                    </b>
                                 </td>
                                 <td align="center" bgcolor="#<%=(p1Black?"FFFFFF":"000000")%>">
                                    <b><font
                                       color="<%=(p1Black?"black":"white")%>"><%=game.getPlayer2Data().getUserIDName()%>
                                    </font>
                                    </b>
                                 </td>
                              </tr>
                           </table>
                        </td>
                     </tr>
                     <tr>
                        <td>
                           <div style="height:250px;position: relative; overflow:hidden;">
                              <div id="movesTable"
                                   style="height:250px; width: 270px; right: -20px; position: absolute; align: right; overflow:auto;">
                                 <table align="left" border=1 width="250px">
                                       <%
String coordinateLetters[] = {"A", "B", "C", "D", "E", "F", "G", "H", "J", "K", "L", "M", "N", "O", "P", "Q", "R", "S", "T"};
int row = 0;
if (isTombstone) {
   for (TombstoneTurnRows.Row r : TombstoneTurnRows.rows(game)) {
%>
                           <tr>
                              <td width="10%" align="center"><%= r.number %></td>
                              <td onclick='selectMove(<%= r.end %>)' id='<%= r.end %>' width="90%" align="center"><%= r.html %></td>
                           </tr>
<%
   }
} else {
for( int i = 0; i < game.getNumMoves(); i++ ) {
    if ((gameId != 63) && (i % 2 == 0)) {
    %>
                                    <tr>
                                       <td align="center"><%= ++row %>
                                       </td>
                                          <%
    }
    if ((gameId == 63) && ((i % 4 == 3) || (i == 0))) {
    %>
                                    <tr>
                                       <td align="center"><%= ++row %>
                                       </td>
                                       <%
                                          }
                                       %>
                                       <td onclick='selectMove(<%=i%>)' id='<%=i%>' width="45%" align="center">
                                          <%=" " + (game.getMove(i) > -1 && game.getMove(i) < gridSize * gridSize ? coordinateLetters[(game.getMove(i) % gridSize)] + (gridSize - (game.getMove(i) / gridSize)) : "PASS")%>
                                          <% if ((gameId == 63) && (i != 0) && (i + 1 < game.getNumMoves())) {
                                             ++i;
                                          %>
                                          - <%="" + coordinateLetters[(game.getMove(i) % gridSize)] + (gridSize - (game.getMove(i) / gridSize))%>
                                          <%
                                             } %>
                                       </td>
                                       <%
                                          if ((gameId != 63) && (i % 2 == 1)) {
                                       %></tr>
                                       <%
    }
    if ((gameId == 63) && (i % 4 == 2)) {
    %>
                     </tr>
                     <%
                           }
                        }
}
                     %>
                  </table>
                  </div>
                  </div>

                  <table align="right" width="250px">
                     <tr>
                        <td width="50%" align="center">
                           <a class="boldbuttons" href="javascript:goBack();"
                              style="width:110px;"><span>back</span></a>
                        </td>
                        <td align="center">
                           <a class="boldbuttons" href="javascript:goForward();"
                              style="width:110px;"><span>forward</span></a>
                        </td>
                     </tr>
                  </table>


                  <table align="right" border=1 width="250px">
                     <tr>
                        <td width="30%">Event
                        </td>
                        <td>
                           <%=game.getEvent()%>
                        </td>
                     </tr>
                     <% if ("Pente.org".equals(game.getShortSite())) { %>
                     <tr>
                        <td width="30%">Player 1
                        </td>
                        <td>
                           <%
                              DSGPlayerData d = dsgPlayerStorer.loadPlayer(game.getPlayer1Data().getUserIDName());
                              PlayerData playerData = game.getPlayer1Data(); %>
                           <%@include file="playerLink.jspf" %> &nbsp;<%= playerData.getRating()  %>
                           <img
                              src="/gameServer/images/<%= SimpleDSGPlayerGameData.getRatingsGifRatingOnly(playerData.getRating()) %>">
                        </td>
                     </tr>
                     <tr>
                        <td>Player 2
                        </td>
                        <td>
                           <%
                              d = dsgPlayerStorer.loadPlayer(game.getPlayer2Data().getUserIDName());
                              playerData = game.getPlayer2Data(); %>
                           <%@include file="playerLink.jspf" %> &nbsp;<%= playerData.getRating()  %>
                           <img
                              src="/gameServer/images/<%= SimpleDSGPlayerGameData.getRatingsGifRatingOnly(playerData.getRating()) %>">
                        </td>
                     </tr>
                     <% } else { %>
                     <tr>
                        <td width="30%">Player 1
                        </td>
                        <td>
                           <%= game.getPlayer1Data().getUserIDName() %>
                        </td>
                     </tr>
                     <tr>
                        <td>Player 2
                        </td>
                        <td>
                           <%= game.getPlayer2Data().getUserIDName() %>
                        </td>
                     </tr>

                     <% } %>

                     <% if (game.getGame().endsWith("D-Pente") || game.getGame().endsWith("DK-Pente")) { %>
                     <tr>
                        <td>
                           Swapped?
                        </td>
                        <td>
                           <%=(game.didPlayersSwap() ? "Yes" : "No")%>
                        </td>
                     </tr>
                     <% } %>
                     <tr>
                        <td>
                           Timer
                        </td>
                        <td>
                           <%=timer%>
                        </td>
                     </tr>
                     <tr>
                        <td>
                           Rated
                        </td>
                        <td>
                           <%=game.getRated() ? "Yes" : "No"%>
                        </td>
                     </tr>
                     <tr>
                        <td>
                           Private
                        </td>
                        <td>
                           <%=game.isPrivateGame() ? "Yes" : "No"%>
                        </td>
                     </tr>
                     <tr>
                        <td>
                           Completion date
                        </td>
                        <td>
                           <%
                              DateFormat profileDateFormat = null;
                              TimeZone playerTimeZone = null;
                              TimeZone tz = TimeZone.getTimeZone(meData.getTimezone());
                              profileDateFormat = new SimpleDateFormat("MM/dd/yyyy HH:mm z");
                              profileDateFormat.setTimeZone(tz);
                           %>
                           <%= profileDateFormat.format(game.getDate().getTime()) %>
                        </td>
                     </tr>
                     <% if (!"".equals(otherGame)) {
                     %>

                     <tr>
                        <td>
                           Set status
                        </td>
                        <td>
                           <%= setStatus + "<br>"%>
                           <script type="text/javascript" src="/gameServer/js/go.js"></script>
                           <a href="javascript:goWH('/gameServer/viewLiveGame?g=<%= otherGame %>&mobile');">other game
                              in the set</a>

                        </td>
                     </tr>

                     <%}%>

                  </table>


               </td>
            </tr>
         </table>


      </td>
   </tr>
</table>


<script type="text/javascript" src="/gameServer/js/LZWEncoder.js"></script>
<script type="text/javascript" src="/gameServer/js/NeuQuant.js"></script>
<script type="text/javascript" src="/gameServer/js/GIFEncoder.js"></script>
<script type="text/javascript" src="/gameServer/js/b64.js"></script>


<%@ include file="gameConstants.jspf" %>
<%@ include file="boardScripts.jspf" %>

<script type="text/javascript">
   var moves = [<%=moves.substring(0, moves.length() - 1)%>];
   var messages = [<%=messages%>];
   var messageMoveNums = [<%=moveNums%>];
   var messageAuthors = [<%=messageAuthors%>];
   var game = <%= ((gameId % 2) == 0)?gameId-1:gameId %>;
   var p1Name = "<%=game.getPlayer1Data().getUserIDName()%>";
   var p2Name = "<%=game.getPlayer2Data().getUserIDName()%>";
   var rated = false;

   var gridSize = <%=gridSize%>;
   var boardCanvas = document.getElementById("board");
   var boardContext = boardCanvas.getContext("2d");
   var indentWidth = (boardCanvas.width / (gridSize + 3)) / 2;
   var indentHeight = (boardCanvas.height / (gridSize + 3)) / 2;
   // var stepX = boardSize / (gridSize - 1);
   // var stepY = boardSize / (gridSize - 1);
   var stepX = 2 * indentWidth;
   var stepY = 2 * indentHeight;
   var radius = stepX * 95 / 200;
   var boardSize = boardCanvas.width - indentWidth * 2;
   var boardColor;

   var drawUntilMove;
   var lastMove;
   var currentMove = -1;

   document.onkeydown = leftRight;

   function selectMove(newMove) {
      // alert("cell " + newMove);
      var cell = document.getElementById('' + newMove);
      cell.style.background = '#AAF';
      resetAbstractBoard(abstractBoard);
      drawUntilMove = newMove + 1;
      if (game === 63 && drawUntilMove != 1) {
         drawUntilMove += 1;
      }
      replayGame(abstractBoard, moves, drawUntilMove);
      boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
      boardContext.fill();
      drawGrid(boardContext, boardColor, gridSize, true);
      drawGame();
      if (isTombstoneGame(game)) {
         tombstoneDrawLastMarks(moves, drawUntilMove);
      } else {
      lastMove = moves[drawUntilMove - 1];
      drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
      if (game === 63 && moves.length > 1) {
         lastMove = moves[drawUntilMove - 2];
         drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
      }
      }
      if (currentMove != -1) {
         var cell = document.getElementById('' + currentMove);
         cell.style.background = '#FFF';
      }
      currentMove = newMove;
   }

   function boardClick(e) {
      if (currentMove != -1) {
         var cell = document.getElementById('' + currentMove);
         cell.style.background = '#FFF';
      }
      currentMove = -1;
      var rect = boardCanvas.getBoundingClientRect();
      var offsetX = rect.left;
      var offsetY = rect.top;
      if ((drawUntilMove != moves.length)) {
         resetAbstractBoard(abstractBoard);
         drawUntilMove = moves.length;
         replayGame(abstractBoard, moves, drawUntilMove);
         boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
         boardContext.fill();
         drawGrid(boardContext, boardColor, gridSize, true);
         drawGame();
         if (isTombstoneGame(game)) {
            tombstoneDrawLastMarks(moves, moves.length);
         } else {
         lastMove = moves[moves.length - 1];
         drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
         if (game === 63 && moves.length > 1) {
            lastMove = moves[moves.length - 2];
            drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
         }
         }
         document.getElementById("movesTable").scrollTop = document.getElementById("movesTable").scrollHeight;
      }
      if (isTombstoneGame(game)) {
         if (moves.length > 0) selectMove(moves.length - 1);
      } else {
      if (game === 63 && moves.length > 1) {
         selectMove(drawUntilMove - 2);
      } else {
         selectMove(drawUntilMove - 1);
      }
      }
   }


   function replayGame(abstractBoard, movesList, until) {
      replayMoves(abstractBoard, movesList, until);
      if (until <= moves.length) {
         if (messageMoveNums.indexOf(until) != -1) {
            var encMessage = messages[messageMoveNums.indexOf(until)];
            const msgAt = messageMoveNums.indexOf(until);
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
         if (game === 57 && moves.length === 1) {
            drawUntilMove = 2;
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

   function init() {
      boardColor = getBoardColor(game);
      boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
      drawGrid(boardContext, boardColor, gridSize, true);
      boardCanvas.addEventListener("click", boardClick, false);
      drawUntilMove = moves.length;
      playedMove = -1;
      lastMove = moves[drawUntilMove - 1];
   }


   init();
   replayGame(abstractBoard, moves, moves.length);
   drawGame();
   if (isTombstoneGame(game)) {
      if (moves.length > 0) selectMove(moves.length - 1);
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


   function drawBoardUntilMove(move) {
      resetAbstractBoard(abstractBoard);
      drawUntilMove = move + 1;
      if (game === 63 && drawUntilMove !== 1) {
         drawUntilMove += 1;
      }
      replayGame(abstractBoard, moves, drawUntilMove);
      boardContext.rect(0, 0, boardCanvas.width, boardCanvas.height);
      boardContext.fillStyle = 'white';
      boardContext.fill();
      drawGrid(boardContext, boardColor, gridSize, true);
      drawGame();
      if (isTombstoneGame(game)) {
         tombstoneDrawLastMarks(moves, drawUntilMove);
      } else {
      lastMove = moves[drawUntilMove - 1];
      drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
      if (game === 63 && moves.length > 1) {
         lastMove = moves[drawUntilMove - 2];
         drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
      }
      }
   }

   function gifer() {
      var encoder = new GIFEncoder();
      encoder.setRepeat(1);
      encoder.setDelay(1000);
      encoder.start();
      if (isTombstoneGame(game)) {
         tombstoneTurns(moves).forEach(function (t) {
            drawBoardUntilMove(t.end);
            encoder.addFrame(boardContext);
         });
      } else if (game === 63 && moves.length > 1) {
         drawBoardUntilMove(0);
         encoder.addFrame(boardContext);
         for (var i = 1; i < moves.length / 2; i++) {
            drawBoardUntilMove(2 * i - 1);
            encoder.addFrame(boardContext);
         }
         if (moves.length % 2 === 0) {
            drawBoardUntilMove(moves.length - 1);
            encoder.addFrame(boardContext);
         }
      } else {
         for (var i = 0; i < moves.length; i++) {
            drawBoardUntilMove(i);
            encoder.addFrame(boardContext);
         }
      }
      encoder.finish();

      var image = new Image();
      var binary_gif = encoder.stream().getData() //notice this is different from the as3gif package!
      image.src = "data:image/gif;base64," + encode64(binary_gif);

      var w = window.open("");
      w.document.write(image.outerHTML);
   }

</script>

</td>
</tr>

<tr>
   <td>

      <br>

      <a class="button" href="/gameServer/pgn.jsp?g=<%= game.getGameID() %>"><span
         style="color:white">Text version</span></a>
      <% if (!game.isPrivateGame()) { %><a class="button" style="clear:right;"
                                           href="/gameServer/forums/post!default.jspa?forumID=27&body=<%= URLEncoder.encode("[game]"+game.getGameID()+"[/game]\n\nEnter your comments here") %>&subject=<%= URLEncoder.encode("Game: " + game.getPlayer1Data().getUserIDName() + " vs. " + game.getPlayer2Data().getUserIDName() + " " + dateFormat.format(game.getDate().getTime())) %>"><span
      style="color:white">Discuss this game</span></a><% } %>
      <a class="button" href="javascript:gifer();"><span style="color:white">Animated GIF</span></a>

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
         <input type="hidden" name="results_order" value="1">
         <input type="hidden" name="zippedPartNumParam" value="0">
      </form>
      <form name="filter_options_data">
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.PLAYER_1_NAME_PARAM%>" value="">
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.PLAYER_2_NAME_PARAM%>" value="">
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.AFTER_DATE_PARAM %>" value="">
         <input type="hidden" name="<%= SimpleGameStorerSearchRequestFilterFormat.BEFORE_DATE_PARAM %>" value="">
         <input type="hidden" name="selectWinner" value="0">
      </form>
      <form name="filter_data">
         <input type="hidden" name="startGameNum" value="0">
      </form>
      <br>
      <br>
   </td>
</tr>

</table>

<%
   }
%>


<%@ include file="end.jsp" %>