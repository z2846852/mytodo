package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class TodoHistoryLedgerTest {
    private val result=TodoResult("00000000-0000-4000-8000-000000000004",
        TodoTask("00000000-0000-4000-8000-000000000005","合成行动",TodoStatus.DONE,"合成备注",1,2,2))
    private fun info()=JSONObject().put("id",1480750895).put("full_name","z2846852/mydiary")
        .put("private",true).put("visibility","private").put("archived",false).put("default_branch","master")
        .put("permissions",JSONObject().put("push",true))
    @Test fun requiresExactPrivateRepoAndWritableBranch() {
        assertEquals("master",TodoHistoryLedger.privateBranch(info()))
        listOf(info().put("id",7),info().put("full_name","other/mydiary"),info().put("visibility","public"),
            info().put("private",false),info().put("archived",true),info().put("default_branch","../other"),
            info().put("permissions",JSONObject().put("push",false))).forEach{
            assertThrows(IllegalArgumentException::class.java){TodoHistoryLedger.privateBranch(it)}
        }
    }
    @Test fun lostReplyRetriesExactBytesWithoutAnotherWrite() {
        var bytes:ByteArray?=null
        var count=0
        assertThrows(java.io.IOException::class.java){
            TodoHistoryLedger.append(result,{bytes},{_,v->count++;bytes=v;throw java.io.IOException()})
        }
        TodoHistoryLedger.append(result,{bytes},{_,_->error("never write again")})
        assertEquals(1,count)
        assertArrayEquals(result.wire().toByteArray(),bytes)
    }
    @Test fun successfulWriteRequiresReadbackAndConflictDoesNotOverwrite() {
        assertThrows(IllegalArgumentException::class.java){TodoHistoryLedger.append(result,{null},{_,_->201})}
        assertThrows(IllegalArgumentException::class.java){
            TodoHistoryLedger.append(result,{"other".toByteArray()},{_,_->error("never overwrite")})
        }
        assertThrows(java.io.IOException::class.java){TodoHistoryLedger.append(result,{null},{_,_->200})}
        var seen:ByteArray?=null
        TodoHistoryLedger.append(result,{seen},{p,v->assertEquals(result.path,p);seen=v;409})
        assertArrayEquals(result.wire().toByteArray(),seen)
    }
    @Test fun responsePathTypeAndContentsAreChecked() {
        val bytes="合法\n".toByteArray()
        val row=JSONObject().put("path",result.path).put("type","file").put("encoding","base64")
            .put("sha","1".repeat(40)).put("size",bytes.size)
            .put("content",java.util.Base64.getEncoder().encodeToString(bytes)+"\n")
        assertArrayEquals(bytes,TodoHistoryLedger.decoded(result.path,row))
        assertThrows(IllegalArgumentException::class.java){TodoHistoryLedger.decoded("wrong",row)}
        assertThrows(IllegalArgumentException::class.java){TodoHistoryLedger.decoded(result.path,row.put("target","link"))}
    }
}
