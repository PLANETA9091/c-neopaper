package dev.cim.live;
import java.util.*;
public final class NativeActionWorldOwnershipProof{
 static int n;
 static void check(boolean b){if(!b)throw new AssertionError("case "+n);n++;}
 public static void main(String[] args){
  UUID a=UUID.fromString("12345678-1000-4000-8000-000000000001"),b=UUID.fromString("12345678-1000-4000-8000-000000000002");
  var o=new NativeActionWorldOwnership<String>();
  check(NativeActionWorldOwnership.parse(new String[]{"adopt","source-world\t"+a}).equals(a));
  check(NativeActionWorldOwnership.parse(new String[]{"adopt"})==null);
  check(NativeActionWorldOwnership.parse(new String[]{"adopt","source-world\tinvalid"})==null);
  check(NativeActionWorldOwnership.parse(new String[]{"source-world\t"+a,"source-world\t"+a})==null);
  check(o.mayAdopt("p",a,false));check(!o.mayAdopt("p",a,true));check(o.mayAdopt("p",null,true));
  check(o.foreign(Set.of("p","q"),a).equals(Set.of("p","q")));
  o.adopted("p",a);check(o.mayAdopt("p",a,true));check(!o.mayAdopt("p",b,true));check(!o.mayAdopt("p",null,true));
  o.adopted("q",b);check(o.foreign(Set.of("p","q","r"),a).equals(Set.of("q","r")));check(o.foreign(Set.of("p","q","r"),b).equals(Set.of("p","r")));check(o.foreign(Set.of("p","q"),null).equals(Set.of("p","q")));
  o.released("p");check(o.foreign(Set.of("p","q"),a).equals(Set.of("p","q")));check(o.mayAdopt("p",b,false));
  o.adopted("p",b);check(o.foreign(Set.of("p","q"),b).isEmpty());o.adopted("p",null);check(o.foreign(Set.of("p","q"),b).equals(Set.of("p")));
  System.out.println("CIM native tracked action world binding PASS "+n+" pure scope assertions");
 }
}
