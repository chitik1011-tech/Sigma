package com.verity.checkers
import org.junit.Assert.*
import org.junit.Test
class RulesTest {
    private fun pos(vararg pieces:Pair<Int,Int>)=Position(List(64){i->pieces.toMap()[i]?:0})
    @Test fun start(){ val p=Rules.initial(); assertEquals(7,Rules.legal(p).size); assertEquals(24,p.board.count{it!=0}) }
    @Test fun backwardsCaptureMandatory(){ val p=pos(26 to 1,35 to -1,40 to 1); val m=Rules.legal(p).single(); assertEquals(listOf(26,44),m.path); assertEquals(-1,Rules.apply(p,m).turn) }
    @Test fun multiCapture(){ val p=pos(42 to 1,35 to -1,21 to -1); val m=Rules.legal(p).single(); assertEquals(listOf(42,28,14),m.path); assertEquals(1,Rules.apply(p,m).board.count{it!=0}) }
    @Test fun promotionDuringCapture(){ val p=pos(17 to 1,10 to -1,21 to -1); val moves=Rules.legal(p); assertTrue(moves.all{it.path[1]==3 && it.victims.size==2}); assertTrue(moves.all{Rules.apply(p,it).board[it.to]==2}) }
    @Test fun flyingKing(){ val p=pos(42 to 2,28 to -1); assertEquals(setOf(21,14,7),Rules.legal(p).map{it.to}.toSet()) }
    @Test fun noMovesLoss(){ assertEquals(-1,Rules.result(listOf(pos(0 to 1)))) }
    @Test fun botLegal(){ val p=Rules.initial(); for(l in 0..4) assertTrue(Bot.choose(p,l) in Rules.legal(p)) }
    @Test fun drawLimits(){ 
        val p=pos(42 to 2,7 to -2,44 to 1,17 to -1,46 to 1,19 to -1)
        assertFalse(Rules.automaticDraw(p.copy(quiet=30,stable=30)))
        assertTrue(Rules.automaticDraw(p.copy(quiet=50,stable=50)))
        assertFalse(Rules.automaticDraw(p.copy(stable=119)))
        assertTrue(Rules.automaticDraw(p.copy(stable=120)))
    }
    @Test fun repetition(){ val p=Rules.initial(); assertEquals(0,Rules.result(listOf(p,p,p))) }
}
