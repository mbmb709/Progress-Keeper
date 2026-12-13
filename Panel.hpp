#pragma once
#include <Geode/ui/Popup.hpp>
#include <Geode/ui/TextInput.hpp>
#include <Geode/utils/general.hpp>
#include <functional>
#include <random>
using namespace geode::prelude;
namespace duo {
inline std::string launch;
inline std::string server(){
    auto url=Mod::get()->getSettingValue<std::string>("server");
    url.erase(0,url.find_first_not_of(" \t\n\r"));
    url.erase(url.find_last_not_of("/ \t\n\r")+1);
    if(url.ends_with("/sync"))url.resize(url.size()-5);
    return url;
}
inline std::string hex(std::string s){
    std::string v;
    for(unsigned char c:s){v+="0123456789abcdef"[c>>4];v+="0123456789abcdef"[c&15];}
    return v.empty()?"-":v;
}
inline std::string unhex(std::string v){
    std::string s;
    if(v.size()%2||v.find_first_not_of("0123456789abcdef")!=std::string::npos)return s;
    auto val=[](char c){return c<='9'?c-'0':c-'a'+10;};
    for(size_t i=0;i<v.size();i+=2)s+=char(16*val(v[i])+val(v[i+1]));
    return s;
}
inline std::string randomID(int n){
    std::random_device rd;
    std::string s;
    while(n-->0)s+="0123456789abcdef"[rd()&15];
    return s;
}
inline std::string token(){
    auto mod=Mod::get();
    auto t=mod->getSavedValue<std::string>("identity5");
    if(mod->getSettingValue<bool>("recover")){
        std::istringstream in(geode::utils::file::readString(mod->getSaveDir()/"duo-recovery.txt").unwrapOr(""));
        std::string id,key;
        if(in>>id>>key && key.size()==32 && key.find_first_not_of("0123456789abcdef")==std::string::npos)t=key;
    }
    if(t.size()!=32){t=randomID(32);mod->setSavedValue("identity5",t);}
    return t;
}
inline std::string nick(){
    auto s=Mod::get()->getSettingValue<std::string>("nickname");
    if(s.empty())s=GameManager::sharedState()->m_playerName;
    std::erase_if(s,[](unsigned char c){return !(c>='a'&&c<='z')&&!(c>='A'&&c<='Z')&&!(c>='0'&&c<='9')&&c!='_';});
    return s.empty()?"Player":s.substr(0,20);
}
struct Person {int id=0;std::string name,role; int online=0; std::string x,y,sx,sy;};
struct Session {
    std::string role,edit,view,admin,cmd="sync",arg="-",meta,notice;
    int me=0,locked=0,hidden=0;
    std::vector<Person> people;
    bool manager()const{return role=="Host"||role=="Admin";}
};
inline void remember(std::string code,std::string name,bool mine){
    auto key=mine?"own5":"joined5";
    std::istringstream in(Mod::get()->getSavedValue<std::string>(key));
    std::string line,list=code+" "+hex(name)+"\n";
    int n=1;
    while(n<8&&std::getline(in,line))if(!line.starts_with(code+" ")){list+=line+"\n";++n;}
    Mod::get()->setSavedValue(key,list);
    Mod::get()->setSavedValue("last5",code);
}
using Action=std::function<void(std::string,std::string,std::string)>;
class Panel:public Popup{
    Action act;
    std::vector<std::function<void()>> actions;
    void clicked(CCObject* sender){
        auto fn=actions.at(static_cast<CCNode*>(sender)->getTag());
        retain();onClose(nullptr);fn();release();
    }
public:
    static Panel* open(std::string title,Action cb){
        auto p=new Panel();
        if(!p->init(378.f,254.f)){delete p;return nullptr;}
        p->autorelease();p->setTitle(title);p->act=cb;
        return p;
    }
    void text(std::string line,float y,float scale=.44f){
        auto l=CCLabelBMFont::create(line.c_str(),"bigFont.fnt");
        l->setScale(std::min(scale,346.f/std::max(1.f,l->getContentSize().width)));
        l->setPosition({189.f,y});m_mainLayer->addChild(l,3);
    }
    TextInput* input(std::string value,std::string hint,float y,int max){
        auto t=TextInput::create(280.f,hint);
        t->setMaxCharCount(max);t->setString(value);
        t->setPosition({189.f,y});m_mainLayer->addChild(t,5);return t;
    }
    void btn(std::string title,float x,float y,std::function<void()> fn,float width=102.f){
        auto b=ButtonSprite::create(title.c_str());
        b->setScale(std::min(.75f,width/b->getContentSize().width));
        auto item=CCMenuItemSpriteExtra::create(b,this,menu_selector(Panel::clicked));
        item->setTag(int(actions.size()));actions.push_back(fn);
        item->setPosition({x,y});m_buttonMenu->addChild(item);
    }
    void op(std::string title,float x,float y,std::string cmd,std::string arg="-",float w=102.f){
        btn(title,x,y,[a=act,cmd,arg]{a(cmd,arg,"");},w);
    }
    void copy(std::string title,std::string code,float y){
        text(title+"    "+code,y+15,.46f);
        btn("Copy "+title,189,y-11,[code]{
            geode::utils::clipboard::write(code);
            Notification::create("Code copied",NotificationIcon::Success)->show();
        },150);
    }
};
inline void recent(bool own,Action a,int page=0){
    auto p=Panel::open(own?"My Levels":"Shared with Me",a);if(!p)return;
    std::istringstream in(Mod::get()->getSavedValue<std::string>(own?"own5":"joined5"));
    std::string code,name;int i=0;
    while(in>>code>>name){
        int pos=i++-page*4;
        if(pos>=0&&pos<4)p->op(unhex(name).substr(0,22)+"  /  "+code,189,190-39*pos,"join",code,315);
    }
    if(!i)p->text(own?"No cloud levels yet.":"No invitations yet.",147);
    p->text("Open a saved room from an empty level.",52,.36f);
    if(page)p->btn("Previous",100,24,[own,a,page]{recent(own,a,page-1);});
    if(i>4*(page+1))p->btn("Next",278,24,[own,a,page]{recent(own,a,page+1);});
    p->show();
}
inline void home(Action a,bool browser,std::string account){
    auto p=Panel::open("Duo Editor",a);if(!p)return;
    p->text("Duo user: "+account,204,.38f);
    if(browser)p->op("Start Sharing",189,172,"host","-",220);
    else{
        p->op("Start Sharing",114,172,"host","-",166);
        p->op("Recover",277,172,"recover","-",120);
    }
    auto field=p->input(Mod::get()->getSettingValue<std::string>("room"),"Invitation code",130,10);
    field->setFilter("0123456789abcdefABCDEF");
    p->btn("Join",189,90,[field,a]{a("join",field->getString(),"");});
    p->btn("My Levels",96,51,[a]{recent(true,a);},155);
    p->btn("Shared with Me",277,51,[a]{recent(false,a);},165);
    p->text("Joining requires an empty level. Use a copy.",19,.34f);p->show();
}
inline void cloud(async::TaskHolder<web::WebResponse>& task,Action a,bool browser){
    web::WebRequest req;
    req.header("Content-Type","text/plain");
    req.bodyString(token()+" "+nick());
    Notification::create("Connecting to Duo...",NotificationIcon::Info,1.f)->show();
    task.spawn(req.post(server()+"/directory"),[a,browser](web::WebResponse response){
        if(!response.ok()){
            FLAlertLayer::create("Duo Cloud","Cannot load your account. Check Server URL and Internet.","OK")->show();return;
        }
        std::istringstream in(response.string().unwrapOr(""));
        std::string account,id,title,role,own,shared;
        if(!(in>>account)||account.size()>20)return;
        while(in>>id>>title>>role){
            if(id.size()!=10||title.size()>160)continue;
            (role=="Host"?own:shared)+=id+" "+title+"\n";
        }
        Mod::get()->setSavedValue("own5",own);
        Mod::get()->setSavedValue("joined5",shared);
        home(a,browser,account);
    });
}
inline void members(Session s,Action a,int page=0){
    auto p=Panel::open("People",a);if(!p)return;
    int n=int(s.people.size());
    for(int i=page*4;i<std::min(page*4+4,n);++i){
        auto u=s.people[i];
        auto title=u.name+" / "+u.role+(u.online?" +":" -");
        if(u.online&&u.x!="-")title+="  ("+u.x+", "+u.y+")";
        float y=194.f-40*(i-page*4);
        if(!s.manager()||u.id==s.me||u.role=="Host"||(s.role=="Admin"&&u.role=="Admin")){p->text(title,y);continue;}
        p->btn(title,189,y,[u,a,s]{
            auto q=Panel::open(u.name,a);if(!q)return;
            auto id=std::to_string(u.id);q->text(u.role,194);
            if(u.role=="Banned")q->op("Unban",189,130,"unban",id);
            else{
                q->op("Viewer",78,148,"Viewer",id);q->op("Editor",189,148,"Editor",id);
                if(s.role=="Host")q->op("Admin",300,148,"Admin",id);
                q->op("Kick",120,85,"kick",id);q->op("Ban",258,85,"ban",id);
                q->text("Ban applies to this device identity.",34,.36f);
            }q->show();
        },312);
    }
    if(page)p->btn("Prev",70,31,[s,a,page]{members(s,a,page-1);});
    if(n>(page+1)*4)p->btn("Next",305,31,[s,a,page]{members(s,a,page+1);});
    p->text("+ online    - offline",31,.32f);p->show();
}
inline void room(Session s,Action a,std::string name,std::string desc){
    auto p=Panel::open("Duo  /  "+s.role,a);if(!p)return;
    p->text(name.substr(0,24)+" / Cloud autosave",202,.39f);
    p->btn("People",75,166,[s,a]{members(s,a);});
    if(s.manager())p->btn("Invite",189,166,[s,a]{
        auto d=Panel::open("Invite a player",a);if(!d)return;
        auto name=d->input("","Duo username",175,20);
        name->setFilter("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_");
        auto send=[a,name](std::string role){
            auto user=name->getString();
            if(user.empty()){Notification::create("Enter a Duo username")->show();return;}
            a("add"+role,user,"");
        };
        d->btn("Viewer",78,125,[send]{send("Viewer");});
        d->btn("Editor",189,125,[send]{send("Editor");});
        if(s.role=="Host")d->btn("Admin",300,125,[send]{send("Admin");});
        d->text("Use their Duo name. They must open DUO once.",88,.36f);
        d->btn("Invite by code",189,45,[s,a]{
        auto q=Panel::open("Invite by role",a);if(!q)return;
        q->copy("Editor",s.edit,189);q->copy("Viewer",s.view,128);
        if(s.role=="Host")q->copy("Admin",s.admin,67);
        q->text("Send only the chosen code to a trusted player.",17,.32f);q->show();
        },185);d->show();
    });
    if(s.role!="Viewer")p->btn("Details",303,166,[a,name,desc]{
        auto q=Panel::open("Level details",a);if(!q)return;
        auto t=q->input(name,"Level name",173,20);
        auto d=q->input(desc,"Description",116,140);
        q->btn("Apply",189,54,[a,t,d]{a("meta",t->getString(),d->getString());});q->show();
    });
    p->op("Save local",75,123,"save");p->op("Test",189,123,"test");p->op("Test LDM",303,123,"ldm");
    if(s.role=="Host"){
        p->op(s.locked?"Unlock":"Lock",75,80,"lock");
        p->op(s.hidden?"Show names":"Hide names",189,80,"hide");
        p->op("New codes",303,80,"reset");
        p->btn("Stop sharing",261,34,[a]{
            createQuickPopup("Stop sharing?","Remove access for all guests and reset invitation codes? Your cloud copy stays in My Levels.","Cancel","Stop",[a](auto*,bool ok){if(ok)a("stop","-","");});
        },155);
    }else p->text("Changes are synced while editing.",80,.36f);
    p->op("Leave",107,34,"leave");p->show();
}
}
