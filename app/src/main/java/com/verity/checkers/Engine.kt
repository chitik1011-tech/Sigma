package com.verity.checkers

import kotlin.math.abs
import kotlin.random.Random

data class Move(val path: List<Int>, val victims: List<Int> = emptyList()) {
    val from get() = path.first()
    val to get() = path.last()
    fun notation() = path.joinToString(if (victims.isEmpty()) "-" else ":") { "${'a'+it%8}${8-it/8}" }
}
data class Position(val board: List<Int>, val turn: Int = 1, val quiet: Int = 0, val stable: Int = 0) {
    fun key() = board.joinToString(",") + "/" + turn
}
object Rules {
    private val dirs = listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
    fun initial() = Position(List(64) { i ->
        val r=i/8; val c=i%8
        if ((r+c)%2==0) 0 else if(r<3) -1 else if(r>4) 1 else 0
    })
    private fun cell(r:Int,c:Int)=if(r in 0..7 && c in 0..7) r*8+c else -1
    private fun crown(p:Int,i:Int)=if(p==1 && i/8==0 || p==-1 && i/8==7) p*2 else p
    fun legal(p:Position):List<Move> {
        val captures=mutableListOf<Move>()
        val b=p.board.toIntArray()
        for(i in 0..63) if(b[i]*p.turn>0) capture(b,i,b[i],listOf(i),emptyList(),captures)
        if(captures.isNotEmpty()) return captures
        val out=mutableListOf<Move>()
        for(i in 0..63) {
            val piece=b[i]
            if(piece*p.turn<=0) continue
            for((dr,dc) in dirs) {
                if(abs(piece)==1 && dr != -p.turn) continue
                var r=i/8+dr; var c=i%8+dc
                while(true) {
                    val j=cell(r,c)
                    if(j<0 || b[j]!=0) break
                    out.add(Move(listOf(i,j)))
                    if(abs(piece)==1) break
                    r+=dr; c+=dc
                }
            }
        }
        return out
    }
    private fun capture(b:IntArray,i:Int,piece:Int,path:List<Int>,taken:List<Int>,out:MutableList<Move>) {
        var extended=false
        for((dr,dc) in dirs) {
            var r=i/8+dr; var c=i%8+dc
            var enemy=-1
            while(true) {
                val j=cell(r,c)
                if(j<0) break
                val q=b[j]
                if(q!=0) {
                    if(q*piece>0 || j in taken || enemy>=0) break
                    enemy=j
                } else if(enemy>=0) {
                    val next=crown(piece,j)
                    b[i]=0; b[j]=next
                    capture(b,j,next,path+j,taken+enemy,out)
                    b[j]=0; b[i]=piece
                    extended=true
                    if(abs(piece)==1) break
                } else if(abs(piece)==1) break
                r+=dr; c+=dc
            }
        }
        if(!extended && taken.isNotEmpty()) out.add(Move(path,taken))
    }
    fun apply(p:Position,m:Move):Position {
        val b=p.board.toMutableList()
        var piece=b[m.from]
        b[m.from]=0
        for(j in m.path.drop(1)) piece=crown(piece,j)
        for(j in m.victims) b[j]=0
        b[m.to]=piece
        return Position(b,-p.turn,if(m.victims.isNotEmpty() || abs(p.board[m.from])==1) 0 else p.quiet+1, if(m.victims.isNotEmpty() || piece!=p.board[m.from]) 0 else p.stable+1)
    }
    fun result(history:List<Position>):Int? {
        val p=history.last()
        if(legal(p).isEmpty()) return -p.turn
        if(history.count { it.board==p.board && it.turn==p.turn }>=3 || automaticDraw(p)) return 0
        // Fifteen moves by the stronger side with at least three kings against a lone king.
        for(side in listOf(1,-1)) {
            fun advantage(q:Position)=q.board.count{it==side*2}>=3 &&
                q.board.count{it*side<0}==1 && q.board.any{it==-side*2}
            if(advantage(p)) {
                val n=history.asReversed().takeWhile(::advantage).drop(1).count{it.turn==side}
                if(n>=15) return 0
            }
        }
        return null
    }
    fun automaticDraw(p:Position):Boolean {
        val n=p.board.count{it!=0}
        val bothKings=p.board.contains(2)&&p.board.contains(-2)
        return (bothKings && when(n){2,3->p.stable>=10;4,5->p.stable>=60;6,7->p.stable>=120;else->false}) ||
            (n in 4..5 && p.quiet>=30) || (n in 6..7 && p.quiet>=50)
    }
}
object Bot {
    private val depths=intArrayOf(1,2,4,6,9)
    private val budgets=longArrayOf(40,100,250,650,1500)
    private class Timeout:RuntimeException()
    fun choose(p:Position,level:Int):Move? {
        val moves=Rules.legal(p)
        if(moves.size<=1) return moves.firstOrNull()
        val l=level.coerceIn(0,4)
        val deadline=System.nanoTime()+budgets[l]*1_000_000
        var best=moves.first()
        for(d in 1..depths[l]) {
            try {
                var score=Int.MIN_VALUE; var candidate=best
                for(m in moves.sortedByDescending { if(it==best) 100 else it.victims.size }) {
                    val v=-search(Rules.apply(p,m),d-1,-100000,-score.coerceAtLeast(-100000),deadline)
                    val value=v+if(l==0) Random.nextInt(-35,36) else 0
                    if(value>score) { score=value; candidate=m }
                }
                best=candidate
            } catch(_:Timeout) { break }
        }
        return best
    }
    private fun search(p:Position,d:Int,a:Int,b:Int,deadline:Long):Int {
        if(System.nanoTime()>deadline || Thread.currentThread().isInterrupted) throw Timeout()
        val moves=Rules.legal(p)
        if(moves.isEmpty()) return -90000-d
        if(Rules.automaticDraw(p)) return 0
        if(d<=0) return evaluate(p)
        var alpha=a
        for(m in moves.sortedByDescending { it.victims.size }) {
            val v=-search(Rules.apply(p,m),d-1,-b,-alpha,deadline)
            if(v>=b) return v
            if(v>alpha) alpha=v
        }
        return alpha
    }
    private fun evaluate(p:Position):Int {
        var s=0
        for((i,q) in p.board.withIndex()) if(q!=0) {
            val side=if(q>0) 1 else -1
            val progress=if(q>0) 7-i/8 else i/8
            val center=7-abs(2*(i%8)-7)
            s+=side*(if(abs(q)==2) 320+center*3 else 100+progress*5+center*2)
        }
        return s*p.turn
    }
}
