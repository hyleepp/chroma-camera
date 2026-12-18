package dev.local.fieldcamera;

import java.io.*;
import java.util.*;
import javax.xml.parsers.*;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.*;
import org.xml.sax.SAXException;
import static dev.local.fieldcamera.XmpPreset.*;

/** Patch only global Camera Raw fields. Keep profile data, local adjustments and other namespaces. */
final class XmpDocument {
    private static String number(float f){return f==(int)f?Integer.toString((int)f):Float.toString(f);}

    static byte[] write(InputStream original,XmpPreset source,XmpPreset draft,String exportName,String notice)throws IOException{
        // The immutable source has already passed XmpPreset.read (including the DTD ban).
        try{
            DocumentBuilderFactory factory=DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);factory.setExpandEntityReferences(false);
            DocumentBuilder builder=factory.newDocumentBuilder();
            builder.setEntityResolver((system,uri)->{throw new SAXException("XMP 含外部引用");});
            Document doc=builder.parse(original);
            if(doc.getDoctype()!=null)throw new IOException("XMP 含 DTD");
            NodeList descriptions=doc.getElementsByTagNameNS(RDF,"Description");
            ArrayList<Element> global=new ArrayList<>();
            for(int i=0;i<descriptions.getLength();i++){
                Element d=(Element)descriptions.item(i);
                Node parent=d.getParentNode();
                if(parent==doc || (RDF.equals(parent.getNamespaceURI())&&"RDF".equals(parent.getLocalName())))global.add(d);
            }
            if(global.isEmpty())throw new IOException("找不到 XMP 全局设置");
            Element target=global.get(0);
            for(Element d:global)if(d.hasAttributeNS(CRS,"ProcessVersion")||d.hasAttributeNS(CRS,"PresetType")){target=d;break;}
            if(exportName!=null){
                if(notice!=null)doc.insertBefore(doc.createComment(notice),doc.getDocumentElement());
                // Export a separate preset identity, leaving both the library and the original untouched.
                remove(global,"UUID");remove(global,"Name");
                target.setAttributeNS(CRS,"crs:UUID",UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT));
                Element name=doc.createElementNS(CRS,"crs:Name"),alt=doc.createElementNS(RDF,"rdf:Alt"),li=doc.createElementNS(RDF,"rdf:li");
                li.setAttributeNS("http://www.w3.org/XML/1998/namespace","xml:lang","x-default");
                li.setTextContent(exportName);alt.appendChild(li);name.appendChild(alt);target.appendChild(name);
            }
            if(source.profile!=null && draft.profile==null){
                // An explicitly disabled LUT becomes a regular preset in the edited copy.
                // The untouched source retains its profile so it can always be re-enabled.
                remove(global,"RGBTable");remove(global,"Table_"+source.profile.id);
                remove(global,"Table_"+source.profile.id.toLowerCase(Locale.ROOT));
                remove(global,"RequiresRGBTables");remove(global,"PresetType");
                target.setAttributeNS(CRS,"crs:PresetType","Normal");
                if(!source.source.fields.get(6))target.setAttributeNS(CRS,"crs:Saturation",number(draft.value(6)));
            }
            for(int i=0;i<FIELD_COUNT;i++)if(draft.value(i)!=source.value(i)){
                remove(global,field(i));
                for(Map.Entry<String,String> alias:ALIASES.entrySet())
                    if(alias.getValue().equals(field(i)))remove(global,alias.getKey());
                target.setAttributeNS(CRS,"crs:"+field(i),number(draft.value(i)));
            }
            for(int c=0;c<4;c++)if(!Arrays.equals(source.knots[c],draft.knots[c])){
                remove(global,CURVES[c]);remove(global,"ToneCurveName2012");
                target.setAttributeNS(CRS,"crs:ToneCurveName2012","Custom");
                Element curve=doc.createElementNS(CRS,"crs:"+CURVES[c]),seq=doc.createElementNS(RDF,"rdf:Seq");
                curve.appendChild(seq);target.appendChild(curve);
                float[] xy=draft.knots[c];
                for(int i=0;i<xy.length;i+=2){
                    Element li=doc.createElementNS(RDF,"rdf:li");
                    li.setTextContent(number(xy[i])+", "+number(xy[i+1]));seq.appendChild(li);
                }
            }
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            Transformer tx=TransformerFactory.newInstance().newTransformer();
            tx.setOutputProperty(OutputKeys.ENCODING,"UTF-8");
            tx.transform(new DOMSource(doc),new StreamResult(bytes));
            if(bytes.size()>LIMIT)throw new IOException("修改后的 XMP 超过 2 MB");
            byte[] packet=bytes.toByteArray();
            XmpPreset check=XmpPreset.read(new ByteArrayInputStream(packet));
            if(!draft.same(check))throw new IOException("XMP 写入校验失败，已保留原版本");
            return packet;
        }catch(ParserConfigurationException|SAXException|TransformerException e){throw new IOException("无法写入此 XMP",e);}
    }
    private static void remove(List<Element> descriptions,String name){
        for(Element d:descriptions){
            d.removeAttributeNS(CRS,name);
            for(Node child=d.getFirstChild(),next;child!=null;child=next){
                next=child.getNextSibling();
                if(CRS.equals(child.getNamespaceURI()) && name.equals(child.getLocalName()))d.removeChild(child);
            }
        }
    }
}
