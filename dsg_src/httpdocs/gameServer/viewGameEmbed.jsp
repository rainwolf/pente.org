<%@ page import="org.pente.game.*,
                 org.pente.gameServer.server.*,
                 org.pente.gameServer.core.*,
                 org.pente.turnBased.web.*,
                 org.pente.turnBased.*,
                 com.jivesoftware.base.*,
                 com.jivesoftware.base.filter.*,
                 java.text.*,
                 java.util.*" %>

<%!
   private static String version;

   public void jspInit() {
      ServletContext ctx = getServletContext();

      Resources globalResources = (Resources) ctx.getAttribute(Resources.class.getName());
      version = globalResources.getAppletVersion();
   }
%>

<%

   //required http params are:
//g=game name
//m=moves

   String gameName = request.getParameter("g");
   String movesList = request.getParameter("m");
   String whiteName = request.getParameter("wn");
   String blackName = request.getParameter("bn");
   if (movesList == null || movesList.equals("") ||
      gameName == null || gameName.equals("")) {
      response.sendError(500, "Invalid request");
      return;
   }
   if (whiteName == null) whiteName = "";
   if (blackName == null) blackName = "";

   int gameId = GridStateFactory.getGameId(gameName);
   boolean isTombstone = GridStateFactory.isTombstone(gameId);
   GridState state = GridStateFactory.createGridState(gameId);
   int gridSize = 19;
   if (gameId == GridStateFactory.TB_GO9) {
      gridSize = 9;
   } else if (gameId == GridStateFactory.TB_GO13) {
      gridSize = 13;
   } else if (gameId == GridStateFactory.RENJU || gameId == GridStateFactory.SPEED_RENJU) {
      gridSize = 15;
   }
   GridCoordinates coords = new AlphaNumericGridCoordinates(gridSize, gridSize);
   String moveStr[] = movesList.split(",");
   String moves = "";
   ArrayList<Integer> gameMoves = new ArrayList<Integer>();
   for (int i = 0; i < moveStr.length; i++) {
      int move;
      if (isTombstone) {
         move = TombstoneCodes.parsePgnToken(moveStr[i].trim());
         if (move < 0) {
            response.sendError(500, "Invalid request");
            return;
         }
      } else {
         java.awt.Point p = coords.getPoint(moveStr[i]);
         move = state.convertMove(p.x, (gridSize - 1) - p.y);
      }
      gameMoves.add(move);
      moves += move + ",";
   }

   int height = 590;
   int width = 770;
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

   String color = request.getParameter("color");
   if (color == null) {
      color = "#FFFFFF";
   }

   boolean isGo = gameId == GridStateFactory.TB_GO || gameId == GridStateFactory.TB_GO9 || gameId == GridStateFactory.TB_GO13;

%>
<html>

<body>


<table>
   <tr>
      <td valign="top" width="60%">
         <canvas id="board" width="500" height="500"></canvas>
      </td>

      <td valign="top">

         <table align="right" border=0 width="250px">
            <tr>
               <td>

                  <table align="right" border=1 width="250px">
                     <tr>
                        <td width="10%"></td>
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
                        <td width="45%" align="center">
                           <b><%= org.pente.gameServer.client.web.HtmlEscape.html(whiteName) %>
                           </b>
                        </td>
                        <td align="center" bgcolor="#000000">
                           <b><font color="white"><%= org.pente.gameServer.client.web.HtmlEscape.html(blackName) %>
                           </font>
                           </b>
                        </td>
                     </tr>
                  </table>
               </td>
            </tr>
            <tr>
               <td>
                  <div style="height:200px;position: relative; overflow:hidden;">
                     <div id="movesTable"
                          style="height:200px; width: 270px; right: -20px; position: absolute; align: right; overflow:auto;">
                        <table align="left" border=1 width="250px">
                              <%
String coordinateLetters[] = {"A", "B", "C", "D", "E", "F", "G", "H", "J", "K", "L", "M", "N", "O", "P", "Q", "R", "S", "T"};
int row = 0;
if (isTombstone) {
   for (TombstoneTurnRows.Row r : TombstoneTurnRows.rows(gameMoves)) {
%>
                           <tr>
                              <td width="10%" align="center"><%= r.number %></td>
                              <td onclick='selectMove(<%= r.end %>)' id='<%= r.end %>' width="90%" align="center"><%= r.html %></td>
                           </tr>
<%
   }
} else {
for( int i = 0; i < gameMoves.size(); i++ ) {
    if ((gameId != 63) && (i % 2 == 0)) {
    %>
                           <tr>
                              <td width="10%" align="center"><%= ++row %>
                              </td>
                                 <%
    }
    if ((gameId == 63) && ((i % 4 == 3) || (i == 0))) {
    %>
                           <tr>
                              <td width="10%" align="center"><%= ++row %>
                              </td>
                              <%
                                 }
                              %>
                              <td onclick='selectMove(<%=i%>)' id='<%=i%>' width="40%" align="center">
                                 <%=" " + coordinateLetters[(gameMoves.get(i) % gridSize)] + (gridSize - (gameMoves.get(i) / gridSize))%>
                                 <% if ((gameId == 63) && (i != 0) && (i + 1 < gameMoves.size())) {
                                    ++i;
                                 %>
                                 - <%="" + coordinateLetters[(gameMoves.get(i) % gridSize)] + (gridSize - (gameMoves.get(i) / gridSize))%>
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

         <table align="right" border=1 width="250px">
            <tr>
               <td width="50%" onclick="goBack()" align="center">
                  <b>back</b>
               </td>
               <td onclick="goForward()" align="center">
                  <b>forward</b>
               </td>
            </tr>
         </table>


      </td>
   </tr>
</table>


</td>
</tr>
</table>


<%@ include file="gameConstants.jspf" %>
<%@ include file="boardScripts.jspf" %>


<script type="text/javascript">
   var moves = [<%=moves.substring(0, moves.length() - 1)%>];
   var game = <%= 50 + (((gameId % 2) == 0)?gameId-1:gameId) %>;
   var p1Name = "<%= org.pente.gameServer.client.web.HtmlEscape.script(whiteName) %>";
   var p2Name = "<%= org.pente.gameServer.client.web.HtmlEscape.script(blackName) %>";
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
   var boardColor;
   var radius = stepX * 95 / 200;
   var boardSize = boardCanvas.width - indentWidth * 2;


   var drawUntilMove;
   var whiteCaptures = 0;
   var blackCaptures = 0;
   var lastMove;
   var currentMove = -1;

   function selectMove(newMove) {
      // alert("cell " + newMove);
      var cell = document.getElementById('' + newMove);
      cell.style.background = 'Yellow';
      resetAbstractBoard(abstractBoard);
      drawUntilMove = newMove + 1;
      if (game == 63 && drawUntilMove != 1) {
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
      if (game == 63 && moves.length > 1) {
         lastMove = moves[drawUntilMove - 2];
         drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
      }
      }
      if (currentMove != -1) {
         var cell = document.getElementById('' + currentMove);
         cell.style.background = '<%= org.pente.gameServer.client.web.HtmlEscape.script(color) %>';
      }
      currentMove = newMove;
   }

   function boardClick(e) {
      if (currentMove != -1) {
         var cell = document.getElementById('' + currentMove);
         cell.style.background = '<%= org.pente.gameServer.client.web.HtmlEscape.script(color) %>';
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
         if (game == 63 && moves.length > 1) {
            lastMove = moves[moves.length - 2];
            drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
         }
         }
         document.getElementById("movesTable").scrollTop = document.getElementById("movesTable").scrollHeight;
      }
      if (isTombstoneGame(game)) {
         if (moves.length > 0) selectMove(moves.length - 1);
      } else {
      if (game == 63 && moves.length > 1) {
         selectMove(drawUntilMove - 2);
      } else {
         selectMove(drawUntilMove - 1);
      }
      }
   }


   function replayGame(abstractBoard, movesList, until) {
      replayMoves(abstractBoard, movesList, until);
   }

   function goBack() {
      if (isTombstoneGame(game)) {
         if (moves.length > 0) selectMove(tombstoneStep(moves, drawUntilMove, -1) - 1);
         return;
      }
      if (drawUntilMove > 1) {
         if (game == 63 && drawUntilMove > 1) {
            if ((drawUntilMove % 2) == 1) {
               drawUntilMove = drawUntilMove - 1;
            }
            c6Move1 = -1;
            c6Move2 = -1;
         }
         if (game == 57 && moves.length == 1) {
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
         if (game == 63 && drawUntilMove > 1) {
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
         if (game == 63 && drawUntilMove > 1) {
            drawUntilMove = drawUntilMove + 1;
         }
         boardContext.clearRect(0, 0, boardCanvas.width, boardCanvas.height);
         drawGrid(boardContext, boardColor, gridSize, true);
         replayGame(abstractBoard, moves, drawUntilMove);
         drawGame();
         lastMove = moves[drawUntilMove - 1];
         drawRedDot(lastMove % gridSize, Math.floor(lastMove / gridSize));
         if (game == 63 && drawUntilMove > 1) {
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
</script>

</body>
</html>