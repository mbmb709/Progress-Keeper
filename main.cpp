#include <Geode/Geode.hpp>
#include <Geode/modify/EditorUI.hpp>
#include <Geode/utils/async.hpp>
#include <Geode/utils/web.hpp>
#include <unordered_map>
#include <sstream>
using namespace geode::prelude;
using Counts = std::unordered_map<std::string,int>;
class $modify(DuoUI, EditorUI) {
    struct Fields {
        async::TaskHolder<web::WebResponse> task;
        Counts known;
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
        f.label->setString("");
        FLAlertLayer::create("Duo Editor",msg,"OK")->show();
    }
    void toggleDuo(CCObject*) {
        auto& f=*m_fields.operator->();
        if(f.busy){f.label->setString("Sync...");return;}
        if(f.active){stopDuo("Disconnected. Save your copy locally.");return;}
        f.url=Mod::get()->getSettingValue<std::string>("server");
        f.code=Mod::get()->getSettingValue<std::string>("room");
        cleanDuo(f.url); cleanDuo(f.code);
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
        if(!f.active || f.busy || m_editorLayer->m_playbackActive) return;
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
                f.queued.clear(); f.cursor=0; f.label->setString(f.code.c_str());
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
            f.label->setString(f.code.c_str());
        }
        if(f.elapsed<(count>20000?3.f:1.f)) return;
        f.elapsed=0;
        auto current=scan();
        std::string body=(f.code.empty()?"HOST":f.code)+" "+std::to_string(f.rev)+"\n";
        for(auto const& [s,n]:f.known)
            for(int i=current.contains(s)?current.at(s):0;i<n;++i) body+="-"+s+"\n";
        for(auto const& [s,n]:current)
            for(int i=f.known.contains(s)?std::max(0,f.known.at(s)):0;i<n;++i) body+="+"+s+"\n";
        f.known=std::move(current);
        f.busy=true;
        web::WebRequest req;
        req.header("Content-Type","text/plain; charset=utf-8");
        req.header("X-Duo-Version","4");
        req.bodyString(body);
        f.task.spawn(req.post(f.url+"/sync"),[this](web::WebResponse response){
            auto& state=*m_fields.operator->();
            state.busy=false;
            if(!response.ok()){
                int status=response.code();
                auto error=response.string().unwrapOr("");
                std::string reason="Check server and try again.";
                if(status<=0)reason="Network error. Check Internet and Server URL.";
                else if(status==404)reason="Server URL incomplete or access key invalid.";
                else if(status==413)reason="Level data too large. Try a smaller copy.";
                else if(status==429)reason="Server busy. Try again shortly.";
                else if(status>=500)reason="Server unavailable. Retry in a moment.";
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
            std::istringstream in(response.string().unwrapOr(""));
            std::string code;
            int rev;
            if(!(in>>code>>rev) || code.size()!=10 || rev<state.rev || in.get()!='\n'){
                stopDuo("Bad server response.");return;
            }
            state.code=code; state.rev=rev;
            std::getline(in,state.pending,'\0');
            state.label->setString(code.c_str());
        });
    }
};
