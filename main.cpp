#include <Geode/Geode.hpp>
#include <Geode/modify/EditorUI.hpp>
#include <Geode/utils/async.hpp>
#include <Geode/utils/web.hpp>
#include <unordered_map>
#include <sstream>
#include <Geode/utils/file.hpp>
#include "Panel.hpp"
using namespace geode::prelude;
using Counts = std::unordered_map<std::string,int>;
class $modify(DuoUI, EditorUI) {
    struct Fields {
        async::TaskHolder<web::WebResponse> task;
        Counts known;
        duo::Session session;
        std::string token,retryBody,sentCmd;
        int retries=0;
        bool pull=false,restoreLdm=false,oldLdm=false;
        float retryDelay=0;
        std::string launch;
        CCNode* markers=nullptr;
        std::string url, code, pending;
        int rev=0;
        float elapsed=0;
        size_t cursor=0;
        std::string queued;
        bool active=false, busy=false;
        CCLabelBMFont* label=nullptr;
    };
    bool init(LevelEditorLayer* layer) {
        if (!EditorUI::init(layer)) return false;
        // A scaled full-screen CCMenu can move its origin off screen.
        auto win=CCDirector::sharedDirector()->getWinSize();
        auto menu=CCMenu::create();
        menu->setID("duo-editor-menu");
        menu->setPosition({win.width*.5f,win.height-49.f});
        auto sprite=ButtonSprite::create("DUO");
        sprite->setScale(.68f);
        auto button=CCMenuItemSpriteExtra::create(sprite,this,menu_selector(DuoUI::toggleDuo));
        button->setID("duo-editor-button");
        button->setPosition({0.f,0.f});
        menu->addChild(button);
        addChild(menu,1000);
        auto label=CCLabelBMFont::create("","goldFont.fnt");
        label->setScale(.45f);
        label->setPosition({win.width*.5f,win.height-74.f});
        addChild(label,1001);
        m_fields->label=label;
        auto markers=CCNode::create();
        markers->setPosition({0,0});
        addChild(markers,999);m_fields->markers=markers;
        m_fields->launch.swap(duo::launch);
        schedule(schedule_selector(DuoUI::syncDuo),0.05f);
        return true;
    }
    static void cleanDuo(std::string& s) {
        auto first=s.find_first_not_of(" \r\n\t");
        if(first==std::string::npos){s.clear();return;}
        s.erase(0,first);
        s.erase(s.find_last_not_of(" \r\n\t")+1);
    }
    static void normalizeDuo(std::string& s) {
        cleanDuo(s);
        while(s.ends_with(';')) s.pop_back();
        cleanDuo(s);
    }
    Counts scan() {
        Counts result; result.reserve(m_editorLayer->m_objects->count());
        for(auto o:CCArrayExt<GameObject*>(m_editorLayer->m_objects)){
            auto s=o->getSaveString(m_editorLayer);
            normalizeDuo(s);
            if(!s.empty()) ++result[s];
        }
        return result;
    }
    void stopDuo(std::string msg) {
        auto& f=*m_fields.operator->();
        f.active=false;
        f.markers->removeAllChildrenWithCleanup(true);
        f.known.clear(); f.retryBody.clear(); f.pending.clear(); f.queued.clear();
        f.label->setString("");
        FLAlertLayer::create("Duo Editor",msg,"OK")->show();
    }
    void toggleDuo(CCObject*) {
        auto& f=*m_fields.operator->();
        duo::Action action=[this](std::string cmd,std::string arg,std::string extra){
            auto& data=*m_fields.operator->();
            if(cmd=="recover"){
                std::istringstream in(geode::utils::file::readString(Mod::get()->getSaveDir()/"duo-recovery.txt").unwrapOr(""));
                std::string code;in>>code;
                if(code.size()==10&&!data.active)startDuo(code);
                else Notification::create("No recovery available")->show();
                return;
            }
            if(cmd=="join"||cmd=="host"){
                if(data.active)return;
                if(cmd=="join"&&arg.empty()){stopDuo("Enter an invitation code.");return;}
                startDuo(cmd=="host"?"":arg);return;
            }
            if(!data.active)return;
            if(cmd=="save"){
                if(data.queued.empty()&&data.pending.empty()){
                    auto ok=m_editorLayer->saveLevel();
                    Notification::create(ok?"Saved locally":"Save failed")->show();
                }else Notification::create("Wait for import")->show();
                return;
            }
            if(cmd=="test"||cmd=="ldm"){
                if(!data.queued.empty()||!data.pending.empty()){Notification::create("Wait for import")->show();return;}
                if(cmd=="ldm"){
                    data.oldLdm=m_editorLayer->m_level->m_lowDetailModeToggled;
                    data.restoreLdm=true;
                    m_editorLayer->m_level->m_lowDetailModeToggled=true;
                }
                onPlaytest(m_playtestBtn);return;
            }
            auto& session=data.session;
            if(session.cmd!="sync"){Notification::create("Action pending")->show();return;}
            if(cmd=="meta"){
                if(arg.empty()){Notification::create("Name required")->show();return;}
                session.meta=duo::hex(arg)+" "+duo::hex(extra);
                arg="-";
            }
            session.cmd=cmd;session.arg=arg;data.elapsed=5;
            if(cmd=="leave"||cmd=="stop")deselectAll();
        };
        if(!f.active){duo::cloud(f.task,action,false);return;}
        if(f.session.role.empty()){Notification::create("Connecting...")->show();return;}
        duo::room(f.session,action,m_editorLayer->m_level->m_levelName,m_editorLayer->m_level->m_levelDesc);
    }
    void startDuo(std::string roomCode){
        auto& f=*m_fields.operator->();
        f.session=duo::Session{};
        f.token=duo::token();
        if(Mod::get()->getSettingValue<bool>("recover")){
            std::istringstream in(geode::utils::file::readString(Mod::get()->getSaveDir()/"duo-recovery.txt").unwrapOr(""));
            std::string code,key;
            if(in>>code>>key && key.size()==32 && key.find_first_not_of("0123456789abcdef")==std::string::npos){
                f.token=key;
                Mod::get()->setSavedValue("identity5",key);
            }
        }
        f.retries=0;f.retryDelay=0;f.pull=!roomCode.empty();
        f.retryBody.clear();
        f.url=Mod::get()->getSettingValue<std::string>("server");
        f.code=roomCode;
        cleanDuo(f.url); cleanDuo(f.code);
        for(auto& c:f.code)if(c>='a'&&c<='f')c-=32;
        while(f.url.ends_with('/'))f.url.pop_back();
        if(f.url.ends_with("/sync"))f.url.resize(f.url.size()-5);
        if(!f.url.starts_with("https://") && !f.url.starts_with("http://")){
            stopDuo("Server URL must start with https:// or http://");return;
        }
        if(!f.code.empty() && (f.code.size()!=10 || f.code.find_first_not_of("0123456789abcdefABCDEF")!=std::string::npos)){
            stopDuo("Join code: use 10 hex characters. Leave it empty to host.");return;
        }
        if(!f.code.empty() && m_editorLayer->m_objects->count()){
            stopDuo("Join from an empty level only.");return;
        }
        f.cursor=0; f.queued.clear(); f.elapsed=5; f.known.clear(); f.pending.clear(); f.rev=0; f.active=true;
        f.label->setString("Wait");
        syncDuo(0);
    }
    void syncDuo(float dt) {
        auto& f=*m_fields.operator->();
        if(!f.launch.empty()){
            auto id=std::move(f.launch);f.launch.clear();startDuo(id);return;
        }
        if(m_editorLayer->m_playbackActive||m_editorLayer->m_playbackMode!=PlaybackMode::Not)return;
        if(f.restoreLdm){m_editorLayer->m_level->m_lowDetailModeToggled=f.oldLdm;f.restoreLdm=false;}
        if(!f.active)return;
        auto win=CCDirector::sharedDirector()->getWinSize();
        auto world=m_editorLayer->m_objectLayer;
        bool visible=Mod::get()->getSettingValue<bool>("markers");
        f.markers->setVisible(visible);
        for(auto const& u:f.session.people){
            if(!visible||u.id==f.session.me||!u.online)continue;
            auto point=[&](std::string x,std::string y){
                return convertToNodeSpace(world->convertToWorldSpace({float(std::atof(x.c_str())),float(std::atof(y.c_str()))}));
            };
            if(auto node=f.markers->getChildByTag(u.id*2)){
                auto pt=point(u.x,u.y);
                auto x=std::clamp(pt.x,61.f,win.width-70.f);
                auto y=std::clamp(pt.y,106.f,win.height-85.f);
                node->setPosition({x,y});
                auto arrow=static_cast<CCLabelBMFont*>(node->getChildByTag(1));
                bool outside=std::abs(pt.x-x)>1||std::abs(pt.y-y)>1;
                arrow->setString(outside?">":"+");
                arrow->setRotation(outside?-std::atan2(pt.y-y,pt.x-x)*57.29578f:0.f);
            }
            if(auto ring=f.markers->getChildByTag(u.id*2+1))ring->setPosition(point(u.sx,u.sy));
        }
        if(f.busy)return;
        if(!f.retryBody.empty()){
            f.retryDelay-=dt;
            if(f.retryDelay<=0)sendDuo();
            return;
        }
        auto count=m_editorLayer->m_objects->count();
        if(count>100000){stopDuo("Limit 100000 objects.");return;}
        f.elapsed+=dt;
        if(!f.queued.empty()){
            size_t end=f.cursor;
            unsigned n=0;
            while(end<f.queued.size() && n<500){
                auto sep=f.queued.find(';',end);
                if(sep==std::string::npos){stopDuo("Invalid data.");return;}
                end=sep+1; ++n;
            }
            if(count+n>100000){stopDuo("Limit 100000 objects.");return;}
            m_editorLayer->createObjectsFromString(f.queued.substr(f.cursor,end-f.cursor),true,true);
            if(m_editorLayer->m_objects->count()!=count+n){
                stopDuo("Import incomplete. Rejoin using a new empty level.");return;
            }
            f.cursor=end;
            if(end==f.queued.size()){
                f.queued.clear(); f.cursor=0; f.label->setString(f.session.role.c_str());
            } else f.label->setString((std::to_string(100*end/f.queued.size())+"%").c_str());
            return;
        }
        if(!f.pending.empty()){
            if((f.pending.starts_with("-") || f.pending.find("\n-")!=std::string::npos) && (m_selectedObject || (m_selectedObjects && m_selectedObjects->count()))) {
                f.label->setString("Deselect");return;
            }
            std::istringstream input(f.pending);
            std::string line, additions;
            Counts remove;
            size_t added=0;
            while(std::getline(input,line)){
                if(line.size()<4 || line[1]!='1' || line[2]!=',' || line.find(';')!=std::string::npos){
                    stopDuo("Invalid data.");return;
                }
                if(line[0]=='+'){++added; additions+=line.substr(1)+";"; ++f.known[line.substr(1)];}
                else if(line[0]=='-'){++remove[line.substr(1)]; --f.known[line.substr(1)];}
                else {stopDuo("Invalid change.");return;}
            }
            std::vector<GameObject*> gone;
            if(!remove.empty()) for(auto o:CCArrayExt<GameObject*>(m_editorLayer->m_objects)){
                auto s=o->getSaveString(m_editorLayer);
                normalizeDuo(s);
                auto it=remove.find(s);
                if(it!=remove.end() && it->second>0){--it->second;gone.push_back(o);}
            }
            if(count-gone.size()+added>100000){stopDuo("Limit 100000 objects.");return;}
            if(!gone.empty()){
                if(m_editorLayer->m_undoObjects) m_editorLayer->m_undoObjects->removeAllObjects();
                if(m_editorLayer->m_redoObjects) m_editorLayer->m_redoObjects->removeAllObjects();
                for(auto o:gone) m_editorLayer->removeObject(o,true);
            }
            f.queued=std::move(additions);
            f.pending.clear();
            if(!f.queued.empty()){f.label->setString("Loading"); return;}
            f.label->setString(f.session.role.c_str());
        }
        if(f.elapsed<(count>20000?3.f:1.f)) return;
        f.elapsed=0;
        auto& ss=f.session;
        auto level=m_editorLayer->m_level;
        std::string pos="- -";
        auto obj=m_selectedObject;
        if(!obj&&m_selectedObjects&&m_selectedObjects->count())obj=static_cast<GameObject*>(m_selectedObjects->objectAtIndex(0));
        if(obj&&Mod::get()->getSettingValue<bool>("markers"))
            pos=std::to_string(int(obj->getPositionX()))+" "+std::to_string(int(obj->getPositionY()));
        std::string camera="- -";
        if(visible){
            auto center=world->convertToNodeSpace({win.width*.5f,win.height*.5f});
            camera=std::to_string(int(std::round(center.x)))+" "+std::to_string(int(std::round(center.y)));
        }
        std::string meta="- -";
        if(f.code.empty())meta=duo::hex(level->m_levelName.empty()?"Untitled":level->m_levelName)+" "+duo::hex(level->m_levelDesc);
        if(ss.cmd=="meta")meta=ss.meta;
        f.sentCmd=ss.cmd;
        std::string body=(f.code.empty()?"HOST":f.code)+" "+std::to_string(f.rev)+" "+f.token+" "+duo::nick()+" "+ss.cmd+" "+ss.arg+" "+pos+" "+meta+" "+std::to_string(std::max(0,level->m_songID))+" "+std::to_string(std::max(0,level->m_audioTrack))+" "+duo::randomID(16)+" "+camera+"\n";
        ss.cmd="sync";ss.arg="-";
        if(!f.pull){
            auto current=scan();
            std::string diff;
            for(auto const& [s,n]:f.known)
                for(int i=current.contains(s)?current.at(s):0;i<n;++i)diff+="-"+s+"\n";
            for(auto const& [s,n]:current)
                for(int i=f.known.contains(s)?std::max(0,f.known.at(s)):0;i<n;++i)diff+="+"+s+"\n";
            if(ss.role=="Viewer"&&!diff.empty()){
                stopDuo("Viewer edits are local only. Rejoin using an empty level.");return;
            }
            body+=diff;f.known=std::move(current);
        }
        f.retryBody=std::move(body);sendDuo();
    }
    void sendDuo(){
        auto& f=*m_fields.operator->();
        f.busy=true;
        web::WebRequest req;
        req.header("Content-Type","text/plain; charset=utf-8");
        req.header("X-Duo-Version","6");
        req.bodyString(f.retryBody);
        f.task.spawn(req.post(f.url+"/v6"),[this](web::WebResponse response){
            auto& state=*m_fields.operator->();
            state.busy=false;
            if(!response.ok()){
                int status=response.code();
                if((status<=0||status>=500)&&state.retries<3&&Mod::get()->getSettingValue<bool>("recover")){
                    state.retryDelay=float(1<<state.retries++);state.label->setString("Retrying...");return;
                }
                auto error=response.string().unwrapOr("");
                std::string reason="Check server and try again.";
                if(status<=0)reason="Network error. Check Internet and Server URL.";
                else if(status==404)reason="Server URL incomplete or access key invalid.";
                else if(status==413)reason="Level data too large. Try a smaller copy.";
                else if(status==429)reason="Server busy. Try again shortly.";
                else if(status>=500)reason="Server unavailable. Retry in a moment.";
                else if(error=="STORAGE")reason="Cloud save failed. Save a local copy now.";
                else if(error=="BANNED")reason="Banned from this room.";
                else if(error=="KICKED")reason="Access revoked. Ask for a new invite.";
                else if(error=="LOCKED")reason="Host has locked the room.";
                else if(error=="DENIED")reason="Action not permitted.";
                else if(error=="READONLY")reason="You have read-only access.";
                else if(error=="META")reason="Name or description too long.";
                else if(error=="OBJECT")reason="Unsupported object data.";
                else if(error=="ROOM")reason="Room expired or missing. Ask host for a new code.";
                else if(error=="FULL")reason="All rooms busy. Wait or join an existing room.";
                else if(error=="LIMIT")reason="Room would exceed 100000 objects.";
                else if(error=="HISTORY")reason="History full. Save and create a new room.";
                else if(error=="REV")reason="Out of sync. Save and rejoin in a new level.";
                else if(error=="HEADER")reason="Invalid request header. Check Join code.";
                else if(error.starts_with("OBJECT ")){
                    auto index=error.substr(7);
                    if(index.size()<16 && index.find_first_not_of("0123456789")==std::string::npos)
                        reason="Invalid object data at record "+index+". Test an empty level.";
                }
                stopDuo("HTTP "+std::to_string(status)+" - "+reason);return;
            }
            state.retryBody.clear();state.retries=0;
            if(state.sentCmd=="stop"||state.sentCmd=="leave"){stopDuo(state.sentCmd=="stop"?"Sharing stopped.":"Disconnected.");return;}
            std::istringstream in(response.string().unwrapOr(""));
            auto& ss=state.session;
            std::string code,title,desc;
            int rev,song,track,num;std::string result;
            auto was=ss.role;
            if(!(in>>code>>rev>>ss.role>>ss.me>>ss.edit>>ss.view>>ss.admin>>ss.locked>>ss.hidden>>title>>desc>>song>>track>>num>>result)
                ||code.size()!=10||rev<state.rev||num<0||num>32||in.get()!='\n'){
                stopDuo("Invalid room data.");return;
            }
            ss.people.clear();
            state.markers->removeAllChildrenWithCleanup(true);
            int k=0,live=0;
            for(int i=0;i<num;i++){
                duo::Person u;
                if(!(in>>u.id>>u.name>>u.role>>u.online>>u.x>>u.y>>u.sx>>u.sy)||in.get()!='\n'){
                    stopDuo("Invalid user list.");return;
                }
                ss.people.push_back(u);
                if(u.online)++live;
                if(u.id==ss.me||!u.online)continue;
                ccColor3B tint={static_cast<GLubyte>(90+(u.id*73)%165),static_cast<GLubyte>(160+(u.id*29)%95),static_cast<GLubyte>(140+(u.id*53)%115)};
                if(u.x!="-"){
                    auto mark=CCNode::create();
                    auto l=CCLabelBMFont::create(u.name.c_str(),"bigFont.fnt");
                    l->setScale(std::min(.34f,100.f/std::max(1.f,l->getContentSize().width)));
                    l->setColor(tint);l->setPosition({0.f,14.f});mark->addChild(l);
                    auto arrow=CCLabelBMFont::create("+","bigFont.fnt");
                    arrow->setScale(.56f);arrow->setColor(tint);mark->addChild(arrow,1,1);
                    mark->setPosition({-999.f,-999.f});state.markers->addChild(mark,1,u.id*2);
                }
                if(u.sx!="-"){
                    auto ring=CCLabelBMFont::create("[   ]","bigFont.fnt");
                    ring->setScale(.66f);ring->setColor(tint);ring->setPosition({-999.f,-999.f});
                    state.markers->addChild(ring,1,u.id*2+1);
                }
            }
            auto level=m_editorLayer->m_level;
            auto name=duo::unhex(title);
            if(name.empty()||name.size()>80||desc.size()>1024){stopDuo("Invalid details.");return;}
            if(!(state.code.empty()&&ss.role=="Host")){
                level->m_levelName=name;level->m_levelDesc=duo::unhex(desc);
                level->m_songID=song;level->m_audioTrack=track;
            }
            if(was.empty()||state.sentCmd=="meta"){
                duo::remember(code,name,ss.role=="Host");
                if(Mod::get()->getSettingValue<bool>("recover")){
                    auto saved=geode::utils::file::writeStringSafe(Mod::get()->getSaveDir()/"duo-recovery.txt",code+" "+state.token+" "+std::to_string(rev));
                    if(!saved)Notification::create("Could not save recovery data")->show();
                }
            }
            state.code=code;state.rev=rev;
            std::getline(in,state.pending,'\0');
            state.pull=false;
            auto label=ss.role+" / "+std::to_string(live)+" online / Cloud";
            state.label->setString(label.c_str());
            if(was!=ss.role)Notification::create("Role: "+ss.role)->show();
            if(result=="ADDED")Notification::create("Added to Shared with Me")->show();
            else if(result=="UNKNOWN")Notification::create("Unknown Duo username")->show();
            else if(result=="EXISTS")Notification::create("Already a member")->show();
            else if(result=="BLOCKED")Notification::create("Check role, ban or room limit")->show();
            else if(state.sentCmd!="sync")Notification::create("Updated")->show();
        });
    }
};

#include <Geode/modify/LevelBrowserLayer.hpp>
class $modify(DuoBrowser, LevelBrowserLayer) {
    struct Fields {async::TaskHolder<web::WebResponse> task;};
    bool init(GJSearchObject* search) {
        if(!LevelBrowserLayer::init(search))return false;
        if(!search||search->m_searchType!=SearchType::MyLevels)return true;
        auto menu=CCMenu::create();
        auto sprite=ButtonSprite::create("DUO");
        sprite->setScale(.68f);
        menu->setPosition({68.f,23.f});
        menu->setID("duo-browser");
        menu->addChild(CCMenuItemSpriteExtra::create(sprite,this,menu_selector(DuoBrowser::openDuo)));
        addChild(menu,1000);return true;
    }
    void openDuo(CCObject*){
        duo::Action open=[](std::string cmd,std::string id,std::string){
            if(cmd=="host"){
                FLAlertLayer::create("Start Sharing","Edit a local level, then press DUO and Start Sharing.","OK")->show();
                return;
            }
            if(id.size()!=10||id.find_first_not_of("0123456789abcdefABCDEF")!=std::string::npos){
                FLAlertLayer::create("Duo","Enter a 10-character code.","OK")->show();return;
            }
            createQuickPopup("Join room?","Create a new local level for this room? An expired code can leave an empty level.","Back","Join",[id](auto*,bool ok){
                if(!ok)return;
                auto lvl=GameLevelManager::sharedState()->createNewLevel();
                if(!lvl)return;
                lvl->m_levelName="Duo Copy";
                duo::launch=id;
                auto scene=LevelEditorLayer::scene(lvl,false);
                if(scene)CCDirector::sharedDirector()->replaceScene(CCTransitionFade::create(.35f,scene));
                else duo::launch.clear();
            });
        };
        duo::cloud(m_fields->task,open,true);
    }
};
