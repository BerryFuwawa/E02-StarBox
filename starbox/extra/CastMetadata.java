package com.e02.starbox.preview;
/** Bounded, inert DIDL title. Never fetch artwork or expose source URLs as a fallback. */
public final class CastMetadata {
 public static String title(String metadata){
  if(metadata==null||metadata.isEmpty()||metadata.length()>32768)return "";
  try{org.w3c.dom.Document document=CastProtocol.parse(metadata);org.w3c.dom.NodeList nodes=document.getElementsByTagNameNS("http://purl.org/dc/elements/1.1/","title");
   if(nodes.getLength()==0)return "";String text=nodes.item(0).getTextContent();StringBuilder clean=new StringBuilder();boolean space=false;int count=0;
   for(int i=0;i<text.length()&&count<160;){int cp=text.codePointAt(i);i+=Character.charCount(cp);if(Character.isWhitespace(cp)||Character.isISOControl(cp)){space=clean.length()>0;continue;}if(cp>=0x202a&&cp<=0x202e||cp>=0x2066&&cp<=0x2069)continue;if(space){clean.append(' ');space=false;}clean.appendCodePoint(cp);count++;}return clean.toString();
  }catch(Exception invalid){return "";}
 }
 public static String didl(String title){return title.isEmpty()?"":"<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>"+CastProtocol.escape(title)+"</dc:title></item></DIDL-Lite>";}
}
