package local.youyu.xiaozhang.store

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

internal object StatementXlsx {
    private fun parse(xml: ByteArray, visit: (XmlPullParser,Int)->Unit) {
        val reader=Xml.newPullParser()
        try {
            reader.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
            reader.setInput(ByteArrayInputStream(xml),null)
            var event=reader.nextToken()
            while(event!=XmlPullParser.END_DOCUMENT) {
                require(event!=XmlPullParser.DOCDECL && event!=XmlPullParser.ENTITY_REF || event==XmlPullParser.ENTITY_REF && reader.name in setOf("amp","lt","gt","quot","apos")) {"不支持含自定义实体的工作簿"}
                visit(reader,event)
                event=reader.nextToken()
            }
        } catch(e:XmlPullParserException){throw IllegalArgumentException("工作簿 XML 格式有误",e)}
    }
    fun read(bytes:ByteArray): List<TableLine> {
        val files=mutableMapOf<String,ByteArray>()
        val sheet=Regex("xl/worksheets/sheet[0-9]+\\.xml")
        var expanded=0;var count=0
        ZipInputStream(bytes.inputStream()).use {zip->
            while(true) {
                val entry=zip.nextEntry ?: break
                require(++count<=300) {"工作簿包含过多文件"}
                val part=Images.readLimited(zip,16*1024*1024-expanded)
                expanded+=part.size
                if(sheet.matches(entry.name) || entry.name in setOf("xl/sharedStrings.xml","xl/workbook.xml")) {
                    require(files.put(entry.name,part)==null) {"工作簿包含同名文件"}
                }
            }
        }
        val workbook=requireNotNull(files["xl/workbook.xml"]) {"请选择已解压的微信或支付宝账单，不支持压缩包"}
        parse(workbook){p,event-> if(event==XmlPullParser.START_TAG && p.name=="workbookPr")
            require(p.getAttributeValue(null,"date1904") !in listOf("1","true")) {"暂不支持 1904 日期制工作簿"} }
        val strings=mutableListOf<String>();var inText=false;var value=StringBuilder()
        files["xl/sharedStrings.xml"]?.let { parse(it){p,event->
            when(event) {
                XmlPullParser.START_TAG -> when(p.name) {"si"->value=StringBuilder();"t"->inText=true}
                XmlPullParser.TEXT,XmlPullParser.CDSECT,XmlPullParser.ENTITY_REF -> if(inText) value.append(p.text)
                XmlPullParser.END_TAG -> when(p.name) {"si"->strings.add(value.toString());"t"->inText=false}
            }
        } }
        val tables=files.filterKeys(sheet::matches).values.map { xml->
            val lines=mutableListOf<TableLine>()
            var cells=mutableListOf<String>();var numeric=mutableSetOf<Int>();var formula=false
            var line=0;var col=0;var type="";var content=false;var raw=StringBuilder()
            parse(xml){p,event->
                when(event) {
                    XmlPullParser.START_TAG -> when(p.name) {
                        "row"->{
                            val row=p.getAttributeValue(null,"r")
                            val next=if(row==null) line+1 else row.toIntOrNull() ?: throw IllegalArgumentException("工作表行号无效")
                            require(next>line) {"工作表行号重复或逆序"}
                            line=next;cells=mutableListOf();numeric=mutableSetOf();formula=false
                        }
                        "c"->{
                            type=p.getAttributeValue(null,"t").orEmpty();raw=StringBuilder()
                            val letters=p.getAttributeValue(null,"r")?.takeWhile {it in 'A'..'Z'}.orEmpty()
                            col=if(letters.isEmpty()) cells.size else letters.fold(0){n,c->n*26+(c-'A'+1)}-1
                            require(letters.length<=3 && col in cells.size..99) {"工作表列号无效或超过 100 列"}
                        }
                        "v","t"->content=true
                        "f"->formula=true
                    }
                    XmlPullParser.TEXT,XmlPullParser.CDSECT,XmlPullParser.ENTITY_REF -> if(content) raw.append(p.text)
                    XmlPullParser.END_TAG -> when(p.name) {
                        "v","t"->content=false
                        "c"->{
                            while(cells.size<col) cells.add("")
                            val cell=if(type=="s") strings.getOrNull(raw.toString().toIntOrNull() ?: -1)
                                ?: throw IllegalArgumentException("工作簿字符串引用无效") else raw.toString()
                            if(type in listOf("","n") && cell.isNotEmpty()) numeric.add(col)
                            cells.add(cell)
                        }
                        "row"->{if(cells.any {it.isNotBlank()}) lines.add(TableLine(line,cells,numeric,formula))
                            require(lines.size<=5100 && line in 1..1048576) {"工作表超过导入行数或行号无效"}}
                    }
                }
            }
            lines
        }.filter {rows->rows.any {r->r.cells.any {it.trim()=="交易时间"}}}
        require(tables.size==1) {"工作簿应包含一张带交易时间表头的明细表"}
        return tables.single()
    }
}
